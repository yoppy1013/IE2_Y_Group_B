package jp.ac.shibaura_it.clientmanagement.control;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import jp.ac.shibaura_it.clientmanagement.entity.RoomState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * ルームの作成・参加・退出・解散・ゲーム開始を行う（UC004〜UC007）。
 * <p>
 * 同じルームへの操作が同時に来ても状態が食い違わないように、ルームを変える処理は
 * そのルームで synchronized にしている（Room 自身のメソッドも同じロックを使う）。
 * ただし、ゲーム開始の App への REST 要求（最大5秒かかる）はロックの外で行う。
 * <p>
 * 設計図の appServerConnector（AppServerConnector）は、App への REST 要求を
 * ClientManagementCommunication.sendRequest が受け持っているので、clientCommunication で代用している。
 */
public class RoomControl {

    private static final Logger LOG = LoggerFactory.getLogger(RoomControl.class);

    // ---- joinRoom・startGame の結果コード（UC005・UC007） ----
    public static final String SUCCESS = "SUCCESS";
    /** 合言葉が空（UC005 Alt-2） */
    public static final String EMPTY_INPUT = "EMPTY_INPUT";
    /** その合言葉のルームがない（UC005 Alt-3） */
    public static final String NOT_FOUND = "NOT_FOUND";
    /** 満員（UC005 Alt-4） */
    public static final String FULL = "FULL";
    /** ゲーム中（UC005 Alt-5。UC007 ではすでに開始済み） */
    public static final String IN_GAME = "IN_GAME";
    /** 仮：すでに別のルーム（または同じルーム）に入っている（設計書にない。二重参加を防ぐため） */
    public static final String ALREADY_IN_ROOM = "ALREADY_IN_ROOM";
    /** 仮：人数が4人に満たない（UC007 Alt-2 の「人数不足」） */
    public static final String NOT_ENOUGH_MEMBERS = "NOT_ENOUGH_MEMBERS";
    /** 仮：App でゲームを始められなかった（UC007 Ex-1 の「失敗」） */
    public static final String START_FAILED = "START_FAILED";
    /** 仮：ルームに入っていない、またはホストでない人がゲーム開始を要求した（設計書にない） */
    public static final String NOT_HOST = "NOT_HOST";

    // ---- CM → クライアントのメッセージの type（仮。班で決まったら直す） ----
    /** 仮：ゲーム開始。App の接続先を知らせる（UC007 の「接続指示(appServerUrl)」） */
    public static final String GAME_STARTED = "GAME_STARTED";
    /** 仮：ゲームを開始できなかった（UC007 の「開始失敗通知」） */
    public static final String GAME_START_FAILED = "GAME_START_FAILED";

    // ---- メッセージの data のキー名（仮） ----
    public static final String KEY_HOST = "host";
    public static final String KEY_MEMBERS = "members";
    public static final String KEY_WS_URL = "wsUrl";
    public static final String KEY_GAME_TOKEN = "gameToken";

    /** App のゲーム作成の受け口（GameApiController） */
    static final String GAME_API_ENDPOINT = "/api/games";

    /** 合言葉の桁数（App の例 "123456" に合わせて6桁の数字） */
    static final int ROOM_PASSWORD_DIGITS = 6;
    private static final SecureRandom GAME_TOKEN_RANDOM = new SecureRandom();

    private RoomList roomList;
    private ClientManagementCommunication clientCommunication;

    /** 合言葉の生成に使う。推測されにくいように SecureRandom にしている */
    private final Random random;

    public RoomControl(RoomList roomList, ClientManagementCommunication clientCommunication) {
        this(roomList, clientCommunication, new SecureRandom());
    }

    /** テストで合言葉を決めるため */
    RoomControl(RoomList roomList, ClientManagementCommunication clientCommunication, Random random) {
        this.roomList = roomList;
        this.clientCommunication = clientCommunication;
        this.random = random;
    }

    /**
     * ルームを作成する（UC004）。作成したユーザはホストとして最初のメンバーになる。
     * ROOM_UPDATED の送信は呼び出し側（ClientManagementCommunication）が行う（UC004 の 4.1）。
     *
     * @return 作成したルーム。host がすでにどこかのルームに入っているときは null
     */
    public Room createRoom(LoginUser host) {
        if (host == null || host.isInRoom()) {
            return null;
        }
        while (true) {
            String password = issueRoomPassword();
            if (roomList.isPasswordUsed(password)) {
                continue;
            }
            Room room = new Room(password, host);
            // isPasswordUsed のあとに同じ合言葉が先に登録された場合は、作り直す
            if (roomList.add(room)) {
                host.setCurrentRoom(room);
                return room;
            }
        }
    }

    /**
     * ルームに参加する（UC005）。成功したら、ルームの全員（参加した人を含む）に ROOM_UPDATED を送る。
     * SUCCESS 以外のときの JOIN_FAILED の送信は呼び出し側が行う（UC005 の E1）。
     *
     * @return 結果コード（SUCCESS・EMPTY_INPUT・NOT_FOUND・FULL・IN_GAME・ALREADY_IN_ROOM）
     */
    public String joinRoom(LoginUser loginUser, String roomPassword) {
        if (roomPassword == null || roomPassword.isBlank()) {
            return EMPTY_INPUT;
        }
        if (loginUser.isInRoom()) {
            return ALREADY_IN_ROOM;
        }
        Room room = roomList.findByPassword(roomPassword.strip());
        if (room == null) {
            return NOT_FOUND;
        }
        synchronized (room) {
            // 探したあとに解散されていたら、もうないものとして扱う
            if (roomList.findByPassword(room.getPassword()) != room) {
                return NOT_FOUND;
            }
            if (room.isFull()) {
                return FULL;
            }
            if (room.isInGame()) {
                return IN_GAME;
            }
            if (!room.addMember(loginUser)) {
                return ALREADY_IN_ROOM;
            }
            loginUser.setCurrentRoom(room);
            sendRoomUpdated(room);
        }
        return SUCCESS;
    }

    /**
     * ルームから退出する（UC006）。ホストが退出したらルームを解散する。
     * 退出した本人への LEFT_ROOM の送信は呼び出し側が行う（UC006 の 6.1）。
     * どのルームにも入っていなければ何もしない。
     * ROOM_DISSOLVED の data は、合言葉と message（解散の理由。画面に出す文）。
     */
    public void leaveRoom(LoginUser loginUser) {
        Room room = loginUser.getCurrentRoom();
        if (room == null) {
            return;
        }
        synchronized (room) {
            // ロックを待つ間に解散されていたら、もう退出済み
            if (loginUser.getCurrentRoom() != room) {
                return;
            }
            if (room.isHost(loginUser)) {
                dissolveRoom(room);
                return;
            }
            room.removeMember(loginUser);
            loginUser.setCurrentRoom(null);
            sendRoomUpdated(room);
        }
    }

    /**
     * ルームを解散する（UC006 Alt-2）。全員の参加中のルームを外し、ホスト以外に ROOM_DISSOLVED を送って、一覧から消す。
     */
    public void dissolveRoom(Room room) {
        synchronized (room) {
            String message = clientCommunication.createMessage(ClientManagementCommunication.ROOM_DISSOLVED,
                    Map.of(ClientManagementCommunication.KEY_ROOM_PASSWORD, room.getPassword(),
                            "message", "ホストが退出したため、ルームが解散されました。"));
            for (LoginUser member : room.getMembers()) {
                if (member.getCurrentRoom() == room) {
                    member.setCurrentRoom(null);
                }
                if (!room.isHost(member)) {
                    clientCommunication.sendMessage(member, message);
                }
            }
            roomList.remove(room);
        }
    }

    /**
     * ホストがゲームを開始する（UC007）。
     * 4人そろっていればゲーム中にして App にゲームの作成を要求し、成功したら全員に App の接続先（GAME_STARTED）を送る。
     * App で失敗したら待機中に戻し、全員に GAME_START_FAILED を送る。
     * 人数不足などで開始しなかったときの通知（開始不可通知）は呼び出し側が行う。
     *
     * @return 結果コード（SUCCESS・NOT_HOST・IN_GAME・NOT_ENOUGH_MEMBERS・START_FAILED）
     */
    public String startGame(LoginUser host) {
        Room room = host.getCurrentRoom();
        if (room == null || !room.isHost(host)) {
            return NOT_HOST;
        }
        List<LoginUser> members;
        synchronized (room) {
            if (room.isInGame()) {
                return IN_GAME;
            }
            if (!room.isFull()) {
                return NOT_ENOUGH_MEMBERS;
            }
            room.setState(RoomState.IN_GAME);
            members = room.getMembers();
        }

        Map<String, String> gameTokens = new LinkedHashMap<>();
        for (LoginUser member : members) {
            gameTokens.put(member.getUserName(), issueGameToken());
        }
        String wsUrl = requestGame(room, members, gameTokens);
        if (wsUrl == null) {
            boolean notifyOriginalMembers = false;
            synchronized (room) {
                if (roomList.findByPassword(room.getPassword()) == room && room.isInGame()) {
                    returnToWaiting(room);
                    if (!room.getMembers().equals(members)) {
                        sendRoomUpdated(room);
                    }
                    notifyOriginalMembers = sameMembers(room.getMembers(), members);
                }
            }
            if (notifyOriginalMembers) {
                String message = clientCommunication.createMessage(GAME_START_FAILED,
                        Map.of(ClientManagementCommunication.KEY_ROOM_PASSWORD, room.getPassword()));
                sendToAll(members, message);
            }
            return START_FAILED;
        }
        boolean startCancelled = false;
        synchronized (room) {
            if (roomList.findByPassword(room.getPassword()) != room
                    || room.getState() != RoomState.IN_GAME
                    || !sameMembers(room.getMembers(), members)) {
                if (roomList.findByPassword(room.getPassword()) == room) {
                    returnToWaiting(room);
                    List<LoginUser> currentMembers = room.getMembers();
                    if (!sameMembers(currentMembers, members)) {
                        sendRoomUpdated(room);
                    }
                    String message = clientCommunication.createMessage(GAME_START_FAILED,
                            Map.of(ClientManagementCommunication.KEY_ROOM_PASSWORD, room.getPassword()));
                    sendToAll(currentMembers, message);
                }
                startCancelled = true;
            } else {
                for (LoginUser member : members) {
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put(ClientManagementCommunication.KEY_ROOM_PASSWORD, room.getPassword());
                    data.put(KEY_WS_URL, wsUrl);
                    data.put(KEY_GAME_TOKEN, gameTokens.get(member.getUserName()));
                    clientCommunication.sendMessage(member, clientCommunication.createMessage(GAME_STARTED, data));
                }
            }
        }
        if (startCancelled) {
            cancelAppGame(room, gameTokens.get(room.getHost().getUserName()));
            return START_FAILED;
        }
        return SUCCESS;
    }

    /**
     * ルームを待機中に戻す（UC007 Ex-1。ゲームが終わったときにも使う）。
     */
    public void returnToWaiting(Room room) {
        room.setState(RoomState.WAITING);
    }

    private boolean sameMembers(List<LoginUser> current, List<LoginUser> requested) {
        if (current.size() != requested.size()) {
            return false;
        }
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i) != requested.get(i)) {
                return false;
            }
        }
        return true;
    }

    private void cancelAppGame(Room room, String hostGameToken) {
        try {
            clientCommunication.sendRequest(
                    "/api/games/" + room.getPassword() + "/cancel",
                    Map.of("userName", room.getHost().getUserName(), KEY_GAME_TOKEN, hostGameToken));
        } catch (IOException e) {
            LOG.warn("App のゲーム作成を取り消せませんでした（{}）：{}", room.getPassword(), e.toString());
        }
    }

    /**
     * 合言葉を作る（UC004 の 2.1）。6桁の数字（先頭の 0 も含む）。使用済みかどうかは呼び出し側が確かめる。
     */
    private String issueRoomPassword() {
        int bound = (int) Math.pow(10, ROOM_PASSWORD_DIGITS);
        return String.format("%0" + ROOM_PASSWORD_DIGITS + "d", random.nextInt(bound));
    }

    /**
     * App にゲームの作成を要求する（UC007 の sendRequest(endpoint, body)）。
     * CM の WebSocket セッションIDは渡さず、ゲーム接続専用トークンを登録する。
     *
     * @return App が返した WebSocket の接続先。失敗したら null
     */
    private String requestGame(Room room, List<LoginUser> members, Map<String, String> gameTokens) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("roomCode", room.getPassword());
        body.put("host", room.getHost().getUserName());
        body.put("members", members.stream().map(member -> {
            Map<String, Object> memberData = new LinkedHashMap<>();
            memberData.put("userName", member.getUserName());
            memberData.put(KEY_GAME_TOKEN, gameTokens.get(member.getUserName()));
            return memberData;
        }).toList());
        try {
            String response = clientCommunication.sendRequest(GAME_API_ENDPOINT, body);
            JsonElement json = JsonParser.parseString(response);
            if (json.isJsonObject()) {
                JsonElement wsUrl = ((JsonObject) json).get("wsUrl");
                if (wsUrl != null && wsUrl.isJsonPrimitive() && !wsUrl.getAsString().isBlank()) {
                    return wsUrl.getAsString();
                }
            }
            LOG.warn("App の応答に wsUrl がありません（{}）", room.getPassword());
            return null;
        } catch (IOException | JsonParseException | IllegalStateException e) {
            LOG.warn("ゲームを開始できませんでした（{}）：{}", room.getPassword(), e.toString());
            return null;
        }
    }

    private String issueGameToken() {
        byte[] token = new byte[32];
        GAME_TOKEN_RANDOM.nextBytes(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    /** ルームの今のメンバー全員に ROOM_UPDATED（合言葉・ホスト・メンバー）を送る */
    private void sendRoomUpdated(Room room) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(ClientManagementCommunication.KEY_ROOM_PASSWORD, room.getPassword());
        data.put(KEY_HOST, room.getHost().getUserName());
        data.put(KEY_MEMBERS, room.getMemberNames());
        sendToAll(room.getMembers(), clientCommunication.createMessage(ClientManagementCommunication.ROOM_UPDATED, data));
    }

    private void sendToAll(List<LoginUser> members, String message) {
        for (LoginUser member : members) {
            clientCommunication.sendMessage(member, message);
        }
    }

    public RoomList getRoomList() {
        return roomList;
    }

    public void setRoomList(RoomList roomList) {
        this.roomList = roomList;
    }

    public ClientManagementCommunication getClientCommunication() {
        return clientCommunication;
    }

    public void setClientCommunication(ClientManagementCommunication clientCommunication) {
        this.clientCommunication = clientCommunication;
    }
}
