package jp.ac.shibaura_it.clientmanagement.control;

import com.google.gson.JsonParser;
import com.google.gson.JsonObject;
import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import jp.ac.shibaura_it.clientmanagement.entity.RoomState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RoomControlTest {

    private RoomList roomList;
    private RecordingCommunication comm;
    private RoomControl roomControl;

    private final LoginUser taro = new LoginUser("taro", "s1");
    private final LoginUser hanako = new LoginUser("hanako", "s2");
    private final LoginUser jiro = new LoginUser("jiro", "s3");
    private final LoginUser saburo = new LoginUser("saburo", "s4");
    private final LoginUser shiro = new LoginUser("shiro", "s5");

    @BeforeEach
    void setUp() {
        roomList = new RoomList();
        comm = new RecordingCommunication();
        roomControl = new RoomControl(roomList, comm, new Random(1));
    }

    /** 決まった順に値を返す Random（合言葉の重複を起こすため） */
    private static Random sequence(int... values) {
        return new Random() {
            private int i = 0;

            @Override
            public int nextInt(int bound) {
                return values[i++];
            }
        };
    }

    private Room fullRoom() {
        Room room = roomControl.createRoom(taro);
        for (LoginUser u : List.of(hanako, jiro, saburo)) {
            assertEquals(RoomControl.SUCCESS, roomControl.joinRoom(u, room.getPassword()));
        }
        comm.sent.clear();
        return room;
    }

    // ---- UC004 ----

    @Test
    @DisplayName("createRoom_6桁の合言葉でルームを作り、ホストを入れる")
    void createRoom() {
        Room room = roomControl.createRoom(taro);

        assertNotNull(room);
        assertTrue(room.getPassword().matches("\\d{6}"));
        assertSame(room, roomList.findByPassword(room.getPassword()));
        assertSame(room, taro.getCurrentRoom());
        assertTrue(room.isHost(taro));
        assertEquals(List.of("taro"), room.getMemberNames());
    }

    @Test
    @DisplayName("createRoom_合言葉が使用済みなら作り直す（先頭の0も残す）")
    void createRoom_retriesUsedPassword() {
        roomControl = new RoomControl(roomList, comm, sequence(42, 42, 7));
        Room first = roomControl.createRoom(taro);
        Room second = roomControl.createRoom(hanako);

        assertEquals("000042", first.getPassword());
        assertEquals("000007", second.getPassword());
    }

    @Test
    @DisplayName("createRoom_すでにルームに入っているなら作らない")
    void createRoom_alreadyInRoom() {
        roomControl.createRoom(taro);

        assertNull(roomControl.createRoom(taro));
        assertEquals(1, roomList.size());
    }

    // ---- UC005 ----

    @Test
    @DisplayName("joinRoom_参加すると全員に ROOM_UPDATED を送る")
    void joinRoom() {
        Room room = roomControl.createRoom(taro);

        assertEquals(RoomControl.SUCCESS, roomControl.joinRoom(hanako, room.getPassword()));

        assertSame(room, hanako.getCurrentRoom());
        List<RecordingCommunication.Sent> updates = comm.sentOfType(ClientManagementCommunication.ROOM_UPDATED);
        assertEquals(List.of("taro", "hanako"), updates.stream().map(RecordingCommunication.Sent::to).toList());
        assertEquals(JsonParser.parseString("[\"taro\",\"hanako\"]"), updates.get(0).data().get("members"));
        assertEquals("taro", updates.get(0).data().get("host").getAsString());
        assertEquals(room.getPassword(),
                updates.get(0).data().get(ClientManagementCommunication.KEY_ROOM_PASSWORD).getAsString());
    }

    @Test
    @DisplayName("joinRoom_合言葉が空なら EMPTY_INPUT")
    void joinRoom_empty() {
        assertEquals(RoomControl.EMPTY_INPUT, roomControl.joinRoom(hanako, " "));
        assertEquals(RoomControl.EMPTY_INPUT, roomControl.joinRoom(hanako, null));
    }

    @Test
    @DisplayName("joinRoom_ルームがなければ NOT_FOUND")
    void joinRoom_notFound() {
        assertEquals(RoomControl.NOT_FOUND, roomControl.joinRoom(hanako, "999999"));
        assertNull(hanako.getCurrentRoom());
    }

    @Test
    @DisplayName("joinRoom_満員なら FULL")
    void joinRoom_full() {
        Room room = fullRoom();

        assertEquals(RoomControl.FULL, roomControl.joinRoom(shiro, room.getPassword()));
        assertNull(shiro.getCurrentRoom());
        assertTrue(comm.sent.isEmpty());
    }

    @Test
    @DisplayName("joinRoom_ゲーム中なら IN_GAME")
    void joinRoom_inGame() {
        Room room = roomControl.createRoom(taro);
        room.setState(RoomState.IN_GAME);

        assertEquals(RoomControl.IN_GAME, roomControl.joinRoom(hanako, room.getPassword()));
    }

    @Test
    @DisplayName("joinRoom_すでにルームに入っているなら ALREADY_IN_ROOM")
    void joinRoom_alreadyInRoom() {
        Room room = roomControl.createRoom(taro);
        Room other = roomControl.createRoom(hanako);

        assertEquals(RoomControl.ALREADY_IN_ROOM, roomControl.joinRoom(hanako, room.getPassword()));
        assertEquals(RoomControl.ALREADY_IN_ROOM, roomControl.joinRoom(taro, room.getPassword()));
        assertSame(other, hanako.getCurrentRoom());
    }

    // ---- UC006 ----

    @Test
    @DisplayName("leaveRoom_ホスト以外が退出すると、残りの全員に ROOM_UPDATED を送る")
    void leaveRoom_member() {
        Room room = roomControl.createRoom(taro);
        roomControl.joinRoom(hanako, room.getPassword());
        roomControl.joinRoom(jiro, room.getPassword());
        comm.sent.clear();

        roomControl.leaveRoom(hanako);

        assertNull(hanako.getCurrentRoom());
        assertEquals(List.of("taro", "jiro"), room.getMemberNames());
        assertEquals(List.of("taro", "jiro"), comm.sentOfType(ClientManagementCommunication.ROOM_UPDATED)
                .stream().map(RecordingCommunication.Sent::to).toList());
    }

    @Test
    @DisplayName("leaveRoom_ホストが退出するとルームを解散し、ホスト以外に ROOM_DISSOLVED を送る")
    void leaveRoom_host() {
        Room room = roomControl.createRoom(taro);
        roomControl.joinRoom(hanako, room.getPassword());
        roomControl.joinRoom(jiro, room.getPassword());
        comm.sent.clear();

        roomControl.leaveRoom(taro);

        assertNull(roomList.findByPassword(room.getPassword()));
        assertNull(taro.getCurrentRoom());
        assertNull(hanako.getCurrentRoom());
        assertNull(jiro.getCurrentRoom());
        assertEquals(List.of("hanako", "jiro"), comm.sentOfType(ClientManagementCommunication.ROOM_DISSOLVED)
                .stream().map(RecordingCommunication.Sent::to).toList());
        assertEquals(comm.sent.size(), comm.sentOfType(ClientManagementCommunication.ROOM_DISSOLVED).size());
    }

    @Test
    @DisplayName("leaveRoom_ルームに入っていなければ何もしない")
    void leaveRoom_notInRoom() {
        roomControl.leaveRoom(hanako);

        assertTrue(comm.sent.isEmpty());
    }

    @Test
    @DisplayName("joinRoom_解散したルームには参加できない")
    void joinRoom_dissolved() {
        Room room = roomControl.createRoom(taro);
        roomControl.leaveRoom(taro);

        assertEquals(RoomControl.NOT_FOUND, roomControl.joinRoom(hanako, room.getPassword()));
    }

    // ---- UC007 ----

    @Test
    @DisplayName("startGame_4人そろっていれば App に要求し、全員に接続先を送る")
    void startGame() {
        Room room = fullRoom();

        assertEquals(RoomControl.SUCCESS, roomControl.startGame(taro));

        assertEquals(RoomState.IN_GAME, room.getState());
        JsonObject request = JsonParser.parseString(comm.requestBodies.get(0)).getAsJsonObject();
        assertEquals(room.getPassword(), request.get("roomCode").getAsString());
        assertEquals("taro", request.get("host").getAsString());
        Map<String, String> tokensByName = new HashMap<>();
        request.getAsJsonArray("members").forEach(member -> {
            JsonObject memberData = member.getAsJsonObject();
            String name = memberData.get("userName").getAsString();
            String token = memberData.get(RoomControl.KEY_GAME_TOKEN).getAsString();
            assertEquals(43, token.length());
            assertFalse(memberData.has("sessionId"));
            tokensByName.put(name, token);
        });
        assertEquals(Set.of("taro", "hanako", "jiro", "saburo"), tokensByName.keySet());
        assertEquals(4L, tokensByName.values().stream().distinct().count());
        List<RecordingCommunication.Sent> started = comm.sentOfType(RoomControl.GAME_STARTED);
        assertEquals(List.of("taro", "hanako", "jiro", "saburo"),
                started.stream().map(RecordingCommunication.Sent::to).toList());
        assertEquals("ws://app:8081/app/game", started.get(0).data().get(RoomControl.KEY_WS_URL).getAsString());
        for (RecordingCommunication.Sent sent : started) {
            String token = sent.data().get(RoomControl.KEY_GAME_TOKEN).getAsString();
            assertEquals(tokensByName.get(sent.to()), token);
            assertEquals(1, tokensByName.values().stream().filter(token::equals).count());
        }
    }

    @Test
    @DisplayName("startGame_App で失敗したら待機中に戻し、全員に開始失敗を送る")
    void startGame_appFailed() {
        Room room = fullRoom();
        comm.appResponse = null;

        assertEquals(RoomControl.START_FAILED, roomControl.startGame(taro));

        assertEquals(RoomState.WAITING, room.getState());
        assertEquals(4, comm.sentOfType(RoomControl.GAME_START_FAILED).size());
        assertTrue(comm.sentOfType(RoomControl.GAME_STARTED).isEmpty());
    }

    @Test
    @DisplayName("startGame_App の応答に wsUrl がなければ失敗として扱う")
    void startGame_noWsUrl() {
        Room room = fullRoom();
        comm.appResponse = "{\"error\":\"x\"}";

        assertEquals(RoomControl.START_FAILED, roomControl.startGame(taro));
        assertEquals(RoomState.WAITING, room.getState());
    }

    @Test
    @DisplayName("startGame_App応答中にメンバーが退出したら開始を取り消し現メンバーだけに失敗を通知")
    void startGame_memberLeavesWhileRequestIsInFlight() {
        Room room = fullRoom();
        comm.requestAction = () -> roomControl.leaveRoom(hanako);
        comm.sent.clear();

        assertEquals(RoomControl.START_FAILED, roomControl.startGame(taro));

        assertEquals(RoomState.WAITING, room.getState());
        assertEquals(List.of("/api/games", "/api/games/" + room.getPassword() + "/cancel"),
                comm.requestEndpoints);
        assertTrue(comm.sentOfType(RoomControl.GAME_STARTED).isEmpty());
        assertEquals(List.of("taro", "jiro", "saburo"),
                comm.sentOfType(RoomControl.GAME_START_FAILED).stream()
                        .map(RecordingCommunication.Sent::to).toList());
    }

    @Test
    @DisplayName("startGame_App応答中にホストが退出して解散したら開始失敗通知を送らない")
    void startGame_roomDissolvedWhileRequestIsInFlight() {
        Room room = fullRoom();
        comm.requestAction = () -> roomControl.leaveRoom(taro);
        comm.sent.clear();

        assertEquals(RoomControl.START_FAILED, roomControl.startGame(taro));

        assertNull(roomList.findByPassword(room.getPassword()));
        assertTrue(comm.sentOfType(RoomControl.GAME_STARTED).isEmpty());
        assertTrue(comm.sentOfType(RoomControl.GAME_START_FAILED).isEmpty());
        assertEquals(List.of("hanako", "jiro", "saburo"),
                comm.sentOfType(ClientManagementCommunication.ROOM_DISSOLVED).stream()
                        .map(RecordingCommunication.Sent::to).toList());
        assertEquals(List.of("/api/games", "/api/games/" + room.getPassword() + "/cancel"),
                comm.requestEndpoints);
    }

    @Test
    @DisplayName("startGame_4人に満たなければ NOT_ENOUGH_MEMBERS で、App に要求しない")
    void startGame_notEnough() {
        Room room = roomControl.createRoom(taro);
        roomControl.joinRoom(hanako, room.getPassword());

        assertEquals(RoomControl.NOT_ENOUGH_MEMBERS, roomControl.startGame(taro));
        assertEquals(RoomState.WAITING, room.getState());
        assertTrue(comm.requestBodies.isEmpty());
    }

    @Test
    @DisplayName("startGame_ホスト以外・ルーム外の人は NOT_HOST")
    void startGame_notHost() {
        fullRoom();

        assertEquals(RoomControl.NOT_HOST, roomControl.startGame(hanako));
        assertEquals(RoomControl.NOT_HOST, roomControl.startGame(shiro));
        assertTrue(comm.requestBodies.isEmpty());
    }

    @Test
    @DisplayName("startGame_ゲーム中にもう一度開始しても IN_GAME で、App に要求しない")
    void startGame_twice() {
        fullRoom();
        roomControl.startGame(taro);

        assertEquals(RoomControl.IN_GAME, roomControl.startGame(taro));
        assertEquals(1, comm.requestBodies.size());
    }

    @Test
    @DisplayName("returnToWaiting_待機中に戻す")
    void returnToWaiting() {
        Room room = roomControl.createRoom(taro);
        room.setState(RoomState.IN_GAME);

        roomControl.returnToWaiting(room);

        assertEquals(RoomState.WAITING, room.getState());
    }
}
