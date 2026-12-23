package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import jp.ac.shibaura_it.clientmanagement.entity.RoomState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ゲーム中のまま残ったルームで、ホストが開始を押したときのテスト。
 * App の代わりに JDK の HttpServer を立て、GET（ゲームの有無）と POST（ゲームの作成）の答えをテストごとに決める。
 * RoomControl は本物をつなぎ、送ったメッセージは {@link RecordingCommunication} で人ごとに記録する。
 */
class ClientManagementCommunicationGameRecoveryTest {

    /** 送ったメッセージを人ごとに記録する（WebSocket の接続は使わない） */
    static class RecordingCommunication extends ClientManagementCommunication {
        final Map<String, BlockingQueue<String>> sent = new ConcurrentHashMap<>();

        RecordingCommunication(String app_server_url, LoginUserList login_user_list) {
            super(app_server_url, login_user_list);
        }

        @Override
        public boolean sendMessage(LoginUser login_user, String msg) {
            sent.computeIfAbsent(login_user.getUserName(), k -> new LinkedBlockingQueue<>()).add(msg);
            return true;
        }

        List<String> messagesTo(LoginUser user) {
            BlockingQueue<String> q = sent.get(user.getUserName());
            return q == null ? List.of() : new ArrayList<>(q);
        }
    }

    private HttpServer fake_app;
    /** 偽の App が受けた要求（"GET /app/api/games/123456" など） */
    private final BlockingQueue<String> requests = new LinkedBlockingQueue<>();
    /** GET に返す状態コード */
    private volatile int get_status = 404;
    /** GET が 200 のときの本文の stale（だれも参加しないまま放置されたゲームか） */
    private volatile boolean get_stale = false;
    /** null でなければ、GET はこれが開くまで答えない */
    private volatile CountDownLatch get_release;
    /** GET が届いたら開く */
    private final CountDownLatch get_arrived = new CountDownLatch(1);

    private RoomList room_list;
    private RoomControl room_control;
    private RecordingCommunication comm;
    private LoginUser host;
    private LoginUser m1;
    private LoginUser m2;
    private LoginUser m3;

    @BeforeEach
    void setUp() throws IOException {
        fake_app = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fake_app.setExecutor(Executors.newCachedThreadPool());
        fake_app.createContext("/app/api/games", this::handleApp);
        fake_app.start();
        useApp("http://127.0.0.1:" + fake_app.getAddress().getPort() + "/app");
    }

    @AfterEach
    void tearDown() {
        CountDownLatch release = get_release;
        if (release != null) {
            release.countDown();
        }
        fake_app.stop(0);
    }

    /** App の URL を決めて、CM の部品とユーザを作り直す */
    private void useApp(String app_url) {
        LoginUserList login_user_list = new LoginUserList();
        comm = new RecordingCommunication(app_url, login_user_list);
        room_list = new RoomList();
        room_control = new RoomControl(room_list, comm);
        comm.setRoomControl(room_control);
        host = new LoginUser("host", "s0");
        m1 = new LoginUser("m1", "s1");
        m2 = new LoginUser("m2", "s2");
        m3 = new LoginUser("m3", "s3");
    }

    private void handleApp(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        exchange.getRequestBody().readAllBytes();
        requests.add(method + " " + path);
        int status;
        String body;
        if ("GET".equals(method)) {
            get_arrived.countDown();
            CountDownLatch release = get_release;
            if (release != null) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            status = get_status;
            body = status == 200
                    ? "{\"roomCode\":\"x\",\"state\":\"PLAYING\",\"gameCount\":0,\"connected\":0,\"stale\":" + get_stale + "}"
                    : "{\"error\":\"ゲームがありません\"}";
        } else if (path.endsWith("/cancel")) {
            status = 204;
            body = null;
        } else {
            status = 201;
            body = "{\"wsUrl\":\"ws://127.0.0.1:1/app/game\"}";
        }
        if (body == null) {
            exchange.sendResponseHeaders(status, -1);
        } else {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }

    /** ホストがルームを作り、members が参加して、ルームをゲーム中のまま残った状態にする */
    private Room roomLeftInGame(LoginUser... members) {
        Room room = room_control.createRoom(host);
        for (LoginUser m : members) {
            assertEquals(RoomControl.SUCCESS, room_control.joinRoom(m, room.getPassword()));
        }
        room.setState(RoomState.IN_GAME);
        comm.sent.clear();
        return room;
    }

    private static String typeOf(String msg) {
        return JsonParser.parseString(msg).getAsJsonObject().get("type").getAsString();
    }

    private static JsonObject dataOf(String msg) {
        return JsonParser.parseString(msg).getAsJsonObject().getAsJsonObject("data");
    }

    private List<String> typesTo(LoginUser user) {
        return comm.messagesTo(user).stream().map(ClientManagementCommunicationGameRecoveryTest::typeOf).toList();
    }

    private List<String> requestList() {
        return new ArrayList<>(requests);
    }

    @Test
    @DisplayName("ゲーム中で開始_Appにゲームが無ければ待機中に戻して開始し直し全員にGAME_STARTEDが届く")
    void restartsWhenAppHasNoGame() {
        Room room = roomLeftInGame(m1, m2, m3);
        get_status = 404;

        comm.onStartGame(host);

        String pw = room.getPassword();
        assertEquals(List.of("GET /app/api/games/" + pw, "POST /app/api/games"), requestList());
        for (LoginUser u : List.of(host, m1, m2, m3)) {
            List<String> msgs = comm.messagesTo(u);
            assertEquals(1, msgs.size(), u.getUserName());
            assertEquals("GAME_STARTED", typeOf(msgs.get(0)));
            assertEquals(pw, dataOf(msgs.get(0)).get("roomPassword").getAsString());
        }
        assertTrue(room.isInGame()); // 新しいゲームが始まった
    }

    @Test
    @DisplayName("ゲーム中で開始_Appにゲームがあれば誰にも何も届かずゲーム中のまま")
    void doesNothingWhenAppHasGame() {
        Room room = roomLeftInGame(m1, m2, m3);
        get_status = 200;

        comm.onStartGame(host);

        assertEquals(List.of("GET /app/api/games/" + room.getPassword()), requestList());
        for (LoginUser u : List.of(host, m1, m2, m3)) {
            assertEquals(List.of(), comm.messagesTo(u), u.getUserName());
        }
        assertTrue(room.isInGame());
    }

    @Test
    @DisplayName("ゲーム中で開始_Appにつながらなければ決めつけずルームはそのままでホストだけにSTART_FAILEDが届く")
    void keepsRoomWhenAppUnreachable() throws IOException {
        int closed_port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed_port = socket.getLocalPort();
        }
        useApp("http://127.0.0.1:" + closed_port + "/app");
        Room room = roomLeftInGame(m1, m2, m3);

        comm.onStartGame(host);

        assertEquals(List.of("START_FAILED"), typesTo(host));
        assertEquals(RoomControl.IN_GAME, dataOf(comm.messagesTo(host).get(0)).get("result").getAsString());
        for (LoginUser u : List.of(m1, m2, m3)) {
            assertEquals(List.of(), comm.messagesTo(u), u.getUserName());
        }
        assertTrue(room.isInGame()); // 動いているゲームを巻き戻さない
    }

    @Test
    @DisplayName("ゲーム中で開始_Appのゲームが放置されていれば待機中に戻して開始し直し全員にGAME_STARTEDが届く")
    void restartsWhenAppGameIsStale() {
        Room room = roomLeftInGame(m1, m2, m3);
        get_status = 200;
        get_stale = true;

        comm.onStartGame(host);

        String pw = room.getPassword();
        assertEquals(List.of("GET /app/api/games/" + pw, "POST /app/api/games"), requestList());
        for (LoginUser u : List.of(host, m1, m2, m3)) {
            assertEquals(List.of("GAME_STARTED"), typesTo(u), u.getUserName());
        }
        assertTrue(room.isInGame());
    }

    @Test
    @DisplayName("ゲーム中で開始_Appのゲームが放置されていなければ何も届かずゲーム中のまま")
    void doesNothingWhenAppGameIsNotStale() {
        Room room = roomLeftInGame(m1, m2, m3);
        get_status = 200;
        get_stale = false;

        comm.onStartGame(host);

        assertEquals(List.of("GET /app/api/games/" + room.getPassword()), requestList());
        for (LoginUser u : List.of(host, m1, m2, m3)) {
            assertEquals(List.of(), comm.messagesTo(u), u.getUserName());
        }
        assertTrue(room.isInGame());
    }

    @Test
    @DisplayName("ゲーム中で開始_Appが500を返したらゲーム中のままホストだけにSTART_FAILEDが届く")
    void sendsStartFailedOnlyToHostWhenAppAnswersError() {
        Room room = roomLeftInGame(m1, m2, m3);
        get_status = 500;

        comm.onStartGame(host);

        assertEquals(List.of("GET /app/api/games/" + room.getPassword()), requestList());
        List<String> to_host = comm.messagesTo(host);
        assertEquals(1, to_host.size());
        assertEquals("START_FAILED", typeOf(to_host.get(0)));
        assertEquals(RoomControl.IN_GAME, dataOf(to_host.get(0)).get("result").getAsString());
        assertEquals(ClientManagementCommunication.GAME_STATE_UNKNOWN_MESSAGE,
                dataOf(to_host.get(0)).get("message").getAsString());
        for (LoginUser u : List.of(m1, m2, m3)) {
            assertEquals(List.of(), comm.messagesTo(u), u.getUserName());
        }
        assertTrue(room.isInGame());
    }

    @Test
    @DisplayName("ゲーム中で開始_App未設定ならゲーム中のままホストだけにSTART_FAILEDが届く")
    void sendsStartFailedWhenAppUrlIsNotSet() {
        useApp(null);
        Room room = roomLeftInGame(m1, m2, m3);

        comm.onStartGame(host);

        assertEquals(List.of("START_FAILED"), typesTo(host));
        assertEquals(RoomControl.IN_GAME, dataOf(comm.messagesTo(host).get(0)).get("result").getAsString());
        assertTrue(room.isInGame());
    }

    @Test
    @DisplayName("ゲーム中で開始_Appにゲームが無く3人なら待機中に戻り人数不足が届きそのあと4人目が参加できる")
    void returnsToWaitingAndReportsNotEnoughMembers() {
        Room room = roomLeftInGame(m1, m2);
        get_status = 404;

        comm.onStartGame(host);

        assertEquals(List.of("GET /app/api/games/" + room.getPassword()), requestList());
        List<String> to_host = comm.messagesTo(host);
        assertEquals(1, to_host.size());
        assertEquals("START_FAILED", typeOf(to_host.get(0)));
        assertEquals(RoomControl.NOT_ENOUGH_MEMBERS, dataOf(to_host.get(0)).get("result").getAsString());
        assertEquals(List.of(), comm.messagesTo(m1));
        assertEquals(RoomState.WAITING, room.getState());

        assertEquals(RoomControl.SUCCESS, room_control.joinRoom(m3, room.getPassword()));
        assertEquals(4, room.getMembers().size());
    }

    @Test
    @DisplayName("待機中から開始_Appにゲームの有無を確かめない")
    void normalStartDoesNotAskApp() {
        Room room = room_control.createRoom(host);
        for (LoginUser m : List.of(m1, m2, m3)) {
            room_control.joinRoom(m, room.getPassword());
        }
        comm.sent.clear();

        comm.onStartGame(host);

        assertEquals(List.of("POST /app/api/games"), requestList());
        for (LoginUser u : List.of(host, m1, m2, m3)) {
            assertEquals(List.of("GAME_STARTED"), typesTo(u), u.getUserName());
        }
    }

    @Test
    @DisplayName("ゲーム中で開始_確かめている間にメンバーが退出しても止まらず残った人の状態が正しい")
    void memberCanLeaveWhileCheckingApp() throws Exception {
        Room room = roomLeftInGame(m1, m2, m3);
        get_status = 404;
        get_release = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> start = pool.submit(() -> comm.onStartGame(host));
            assertTrue(get_arrived.await(5, TimeUnit.SECONDS), "App に確認が届かない");

            // App の答えを止めている間に、ほかの人が退出できる（ルームのロックを持ったまま待っていない）
            Future<?> leave = pool.submit(() -> room_control.leaveRoom(m3));
            leave.get(5, TimeUnit.SECONDS);
            assertFalse(start.isDone());

            get_release.countDown();
            start.get(10, TimeUnit.SECONDS);
        }

        assertEquals(RoomState.WAITING, room.getState());
        assertEquals(List.of(host, m1, m2), room.getMembers());
        assertNull(m3.getCurrentRoom());
        assertSame(room, m1.getCurrentRoom());
        // 3人になったので開始し直しは人数不足。App にゲームの作成は頼まない
        assertEquals(List.of("GET /app/api/games/" + room.getPassword()), requestList());
        assertEquals(List.of("ROOM_UPDATED", "START_FAILED"), typesTo(host));
        assertEquals(RoomControl.NOT_ENOUGH_MEMBERS,
                dataOf(comm.messagesTo(host).get(1)).get("result").getAsString());
        assertEquals(List.of("ROOM_UPDATED"), typesTo(m1));
        assertEquals(List.of("ROOM_UPDATED"), typesTo(m2));
    }

    @Test
    @DisplayName("ゲーム中で開始_確かめている間にルームが解散されたら何もしない")
    void doesNothingWhenRoomDissolvedWhileChecking() throws Exception {
        Room room = roomLeftInGame(m1, m2, m3);
        get_status = 404;
        get_release = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(1)) {
            Future<?> start = pool.submit(() -> comm.onStartGame(host));
            assertTrue(get_arrived.await(5, TimeUnit.SECONDS), "App に確認が届かない");
            room_control.dissolveRoom(room);
            get_release.countDown();
            start.get(10, TimeUnit.SECONDS);
        }

        assertNull(room_list.findByPassword(room.getPassword()));
        assertEquals(List.of("GET /app/api/games/" + room.getPassword()), requestList());
        assertEquals(List.of(), comm.messagesTo(host));
        for (LoginUser u : List.of(m1, m2, m3)) {
            assertEquals(List.of("ROOM_DISSOLVED"), typesTo(u), u.getUserName());
        }
    }
}
