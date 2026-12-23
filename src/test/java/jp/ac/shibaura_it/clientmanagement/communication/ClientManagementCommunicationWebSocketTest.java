package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import jp.ac.shibaura_it.clientmanagement.control.AccountControl;
import jp.ac.shibaura_it.clientmanagement.control.DisconnectControl;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import jp.ac.shibaura_it.clientmanagement.entity.RoomState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spring Boot の組み込み Tomcat を実際に起動し、WebSocket で接続して確かめる結合テスト。
 * <p>
 * 起動クラスは使わず、テスト用の設定 {@link TestApp} で必要なこと（{@code @EnableWebSocket} と Bean の作成）だけを行う。
 * 振り分けは、テスト用の子クラス {@link RecordingCommunication} で「どこに振り分けられたか」を記録して確かめる。
 * ログアウト・ゲーム開始・解散の通知は、本物の Control をつないで（{@link #useRealControls()}）、届くメッセージで確かめる。
 */
@SpringBootTest(classes = ClientManagementCommunicationWebSocketTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClientManagementCommunicationWebSocketTest {

    /** CM の起動クラスの代わり。このテストのクラスだけを読み込む（他のサーバの Bean は混ざらない） */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableWebSocket
    static class TestApp {
        /** App の URL のポート。ふだんは閉じている。App が必要なテストだけ、このポートで偽の App を立てる */
        static volatile int app_port;

        @Bean
        LoginUserList loginUserList() {
            return new LoginUserList();
        }

        @Bean
        RecordingCommunication clientManagementCommunication(LoginUserList login_user_list) throws IOException {
            // App につながらない URL（空いているポートを探して、すぐ閉じたもの）
            try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                app_port = socket.getLocalPort();
                return new RecordingCommunication("http://127.0.0.1:" + app_port + "/app", login_user_list);
            }
        }
    }

    /** 振り分け先を記録するテスト用の子クラス。use_real_handlers が true なら、記録の代わりに本物の処理をする */
    static class RecordingCommunication extends ClientManagementCommunication {
        final BlockingQueue<String> opened_sessions = new LinkedBlockingQueue<>();
        final BlockingQueue<String> calls = new LinkedBlockingQueue<>();
        final BlockingQueue<String> disconnected = new LinkedBlockingQueue<>();
        volatile boolean throw_on_create;
        volatile boolean throw_on_disconnect;
        volatile boolean use_real_handlers;
        /** 本物の切断処理で起きた例外 */
        final BlockingQueue<RuntimeException> disconnect_errors = new LinkedBlockingQueue<>();

        RecordingCommunication(String app_server_url, LoginUserList login_user_list) {
            super(app_server_url, login_user_list);
        }

        void reset() {
            opened_sessions.clear();
            calls.clear();
            disconnected.clear();
            throw_on_create = false;
            throw_on_disconnect = false;
            use_real_handlers = false;
            disconnect_errors.clear();
        }

        @Override
        public void afterConnectionEstablished(WebSocketSession session) {
            super.afterConnectionEstablished(session);
            opened_sessions.add(session.getId());
        }

        @Override
        protected void onCreateRoom(LoginUser login_user, JsonObject data) {
            if (throw_on_create) {
                throw new IllegalStateException("テスト用の例外");
            }
            if (use_real_handlers) {
                super.onCreateRoom(login_user, data);
                return;
            }
            calls.add("CREATE_ROOM:" + login_user.getUserName() + ":" + data);
        }

        @Override
        protected void onJoinRoom(LoginUser login_user, JsonObject data) {
            if (use_real_handlers) {
                super.onJoinRoom(login_user, data);
                return;
            }
            calls.add("JOIN_ROOM:" + login_user.getUserName() + ":" + data);
        }

        @Override
        protected void onLeaveRoom(LoginUser login_user, JsonObject data) {
            if (use_real_handlers) {
                super.onLeaveRoom(login_user, data);
                return;
            }
            calls.add("LEAVE_ROOM:" + login_user.getUserName() + ":" + data);
        }

        @Override
        protected void onDisconnect(String session_id) {
            try {
                if (throw_on_disconnect) {
                    throw new IllegalStateException("テスト用の例外");
                }
                if (use_real_handlers) {
                    super.onDisconnect(session_id);
                }
            } catch (RuntimeException e) {
                disconnect_errors.add(e);
                throw e;
            } finally {
                disconnected.add(session_id); // 処理が終わってから知らせる
            }
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private RecordingCommunication comm;

    @Autowired
    private LoginUserList login_user_list;

    private final List<TestClient> clients = new ArrayList<>();

    /** useRealControls で作る、そのテストだけのルームの一覧 */
    private RoomList room_list;

    @BeforeEach
    void setUp() {
        // Spring のコンテキスト（サーバ）はテストの間で共有されるので、前のテストの状態を消す
        comm.reset();
        for (LoginUser user : login_user_list.getAll()) {
            login_user_list.remove(user);
        }
        comm.setAccountControl(null);
        comm.setRoomControl(null);
        comm.setDisconnectControl(null);
    }

    @AfterEach
    void tearDown() {
        for (TestClient c : clients) {
            c.abort();
        }
    }

    // ------------------------------------------------------------------
    // 接続
    // ------------------------------------------------------------------

    @Test
    @DisplayName("lobby_wsに接続できる")
    void connectsToLobbyWs() throws Exception {
        TestClient c = connect();
        assertNotNull(sessionIdOf(c));
        assertTrue(comm.isConnected(c.session_id));
    }

    @Test
    @DisplayName("違うパスには接続できない")
    void rejectsOtherPath() {
        ExecutionException e = assertThrows(ExecutionException.class, () -> HttpClient.newHttpClient()
                .newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/lobby"), new TestClient())
                .get(5, TimeUnit.SECONDS));
        assertNotNull(e.getCause());
    }

    /**
     * クライアントはブラウザ（http://<アドレス>:8082 で配る画面）なので、CM とは別のオリジンから接続してくる。
     * 接続元を絞るかは班の判断待ちで、突合まではすべて許可する。絞ることになったら、このテストを直す。
     */
    @Test
    @DisplayName("Originヘッダが別のホストでも接続できる")
    void acceptsOriginFromAnotherHost() throws Exception {
        TestClient c = new TestClient();
        c.ws = HttpClient.newHttpClient().newWebSocketBuilder()
                .header("Origin", "http://192.0.2.1:9999")
                .buildAsync(URI.create(wsUrl()), c)
                .get(5, TimeUnit.SECONDS);
        clients.add(c);
        assertNotNull(comm.opened_sessions.poll(5, TimeUnit.SECONDS));
    }

    // ------------------------------------------------------------------
    // 受信と振り分け
    // ------------------------------------------------------------------

    @Test
    @DisplayName("receiveMessage_ログイン済みならtypeごとに振り分けdataとLoginUserが渡る")
    void receiveMessageDispatchesByTypeWhenLoggedIn() throws Exception {
        TestClient c = connect();
        loginAs("alice", c);

        c.send("{\"type\":\"CREATE_ROOM\"}");
        assertEquals("CREATE_ROOM:alice:{}", comm.calls.poll(5, TimeUnit.SECONDS));

        c.send("{\"type\":\"JOIN_ROOM\",\"data\":{\"roomPassword\":\"1234\"}}");
        assertEquals("JOIN_ROOM:alice:{\"roomPassword\":\"1234\"}", comm.calls.poll(5, TimeUnit.SECONDS));

        c.send("{\"type\":\"LEAVE_ROOM\",\"data\":null}");
        assertEquals("LEAVE_ROOM:alice:{}", comm.calls.poll(5, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("receiveMessage_ログインしていなければ振り分けない")
    void receiveMessageDoesNotDispatchWhenNotLoggedIn() throws Exception {
        TestClient c = connect();
        sessionIdOf(c);
        c.send("{\"type\":\"CREATE_ROOM\"}");
        assertNull(comm.calls.poll(500, TimeUnit.MILLISECONDS));
        assertTrue(comm.isConnected(c.session_id));
    }

    @Test
    @DisplayName("receiveMessage_形式が正しくないものや未対応のtypeは無視して接続は続く")
    void receiveMessageIgnoresMalformedOrUnknownTypeAndKeepsConnection() throws Exception {
        TestClient c = connect();
        loginAs("alice", c);
        for (String bad : List.of("これはJSONではない", "[1,2]", "{\"data\":{}}", "{\"type\":3}",
                "{\"type\":\"JOIN_ROOM\",\"data\":\"文字列\"}", "{\"type\":\"JOIN_ROOM\"", "{\"type\":\"NO_SUCH\"}")) {
            c.send(bad);
        }
        c.send("{\"type\":\"LEAVE_ROOM\"}");
        // 不正なものはどれも振り分けられず、最後の正しいものだけが届く
        assertEquals("LEAVE_ROOM:alice:{}", comm.calls.poll(5, TimeUnit.SECONDS));
        assertNull(comm.calls.poll(300, TimeUnit.MILLISECONDS));
        assertTrue(comm.isConnected(c.session_id));
    }

    @Test
    @DisplayName("receiveMessage_処理で例外が起きるとERRORが届き接続は続く")
    void receiveMessageSendsErrorAndKeepsConnectionWhenHandlerThrows() throws Exception {
        TestClient c = connect();
        loginAs("alice", c);
        comm.throw_on_create = true;
        c.send("{\"type\":\"CREATE_ROOM\"}");
        JsonObject error = c.next();
        assertEquals("ERROR", typeOf(error));
        // data は決まった文だけで、例外の内容は入っていない
        assertEquals("{\"message\":\"サーバで問題が発生しました。もう一度お試しください。\"}", error.get("data").toString());
        c.send("{\"type\":\"LEAVE_ROOM\"}");
        assertEquals("LEAVE_ROOM:alice:{}", comm.calls.poll(5, TimeUnit.SECONDS));
        assertTrue(comm.isConnected(c.session_id));
    }

    @Test
    @DisplayName("複数の接続が同じインスタンスで処理され別々のセッションIDになる")
    void multipleConnectionsShareInstanceWithDistinctSessionIds() throws Exception {
        TestClient a = connect();
        TestClient b = connect();
        String id_a = sessionIdOf(a);
        String id_b = sessionIdOf(b);
        assertNotEquals(id_a, id_b);
        assertTrue(comm.isConnected(id_a));
        assertTrue(comm.isConnected(id_b));
        login_user_list.add(new LoginUser("alice", id_a));
        login_user_list.add(new LoginUser("bob", id_b));
        a.send("{\"type\":\"CREATE_ROOM\"}");
        assertEquals("CREATE_ROOM:alice:{}", comm.calls.poll(5, TimeUnit.SECONDS));
        b.send("{\"type\":\"CREATE_ROOM\"}");
        assertEquals("CREATE_ROOM:bob:{}", comm.calls.poll(5, TimeUnit.SECONDS));
    }

    // ------------------------------------------------------------------
    // ログアウト・ゲーム開始・解散の通知（本物の Control をつなぐ）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("LOGOUT_メンバーなら退出して残った人にROOM_UPDATEDが届く")
    void logoutByMemberLeavesRoom() throws Exception {
        useRealControls();
        TestClient host = loginClient("logoutMh");
        TestClient member = loginClient("logoutMm");
        String password = createRoom(host);
        joinRoom(password, member, host);

        member.send("{\"type\":\"LOGOUT\"}");

        assertEquals("LOGOUT_SUCCESS", typeOf(member.next()));
        JsonObject updated = host.next();
        assertEquals("ROOM_UPDATED", typeOf(updated));
        assertEquals("[\"logoutMh\"]", updated.getAsJsonObject("data").get("members").toString());
        assertNothingArrived(member, host);
        assertEquals(List.of("logoutMh"), room_list.findByPassword(password).getMemberNames());
        assertFalse(login_user_list.isLoggedIn("logoutMm"));
    }

    @Test
    @DisplayName("LOGOUT_ホストなら解散してほかの人にROOM_DISSOLVEDが届く")
    void logoutByHostDissolvesRoom() throws Exception {
        useRealControls();
        TestClient host = loginClient("logoutHh");
        TestClient member = loginClient("logoutHm");
        String password = createRoom(host);
        joinRoom(password, member, host);

        host.send("{\"type\":\"LOGOUT\"}");

        assertEquals("LOGOUT_SUCCESS", typeOf(host.next()));
        assertEquals("ROOM_DISSOLVED", typeOf(member.next()));
        assertNothingArrived(host, member);
        assertNull(room_list.findByPassword(password));
        assertNull(login_user_list.findByUserName("logoutHm").getCurrentRoom());
        assertFalse(login_user_list.isLoggedIn("logoutHh"));
    }

    @Test
    @DisplayName("LOGOUT_そのあと切断しても例外にならず同じ名前でログインしてルームを作れる")
    void disconnectAfterLogoutIsHarmlessAndUserCanLoginAgain() throws Exception {
        useRealControls();
        TestClient first = loginClient("logoutR");
        createRoom(first);
        first.send("{\"type\":\"LOGOUT\"}");
        assertEquals("LOGOUT_SUCCESS", typeOf(first.next()));
        first.close();
        awaitDisconnected(first.session_id);
        assertTrue(comm.disconnect_errors.isEmpty(), () -> "切断処理で例外：" + comm.disconnect_errors);

        TestClient second = connect();
        login(second, "logoutR");
        String password = createRoom(second);
        assertEquals(List.of("logoutR"), room_list.findByPassword(password).getMemberNames());
        assertEquals(1, room_list.size());
    }

    @Test
    @DisplayName("START_GAME_人数不足なら本人だけにSTART_FAILEDが届く")
    void startGameNotEnoughMembersNotifiesOnlySender() throws Exception {
        useRealControls();
        TestClient host = loginClient("startNh");
        TestClient member = loginClient("startNm");
        joinRoom(createRoom(host), member, host);

        host.send("{\"type\":\"START_GAME\"}");

        assertStartFailed(host.next(), "NOT_ENOUGH_MEMBERS", "4人そろっていないため、ゲームを開始できません。");
        assertNothingArrived(host, member);
    }

    @Test
    @DisplayName("START_GAME_ホスト以外なら本人だけにSTART_FAILEDが届く")
    void startGameByNonHostNotifiesOnlySender() throws Exception {
        useRealControls();
        TestClient host = loginClient("startHh");
        TestClient member = loginClient("startHm");
        TestClient outsider = loginClient("startHo"); // ルームに入っていない
        joinRoom(createRoom(host), member, host);

        for (TestClient c : List.of(member, outsider)) {
            c.send("{\"type\":\"START_GAME\"}");
            assertStartFailed(c.next(), "NOT_HOST", "ゲームを開始できるのはホストだけです。");
        }
        assertNothingArrived(member, outsider, host);
    }

    @Test
    @DisplayName("START_GAME_ルームがゲーム中でAppにゲームがあればホストにもメンバーにも何も届かない")
    void startGameWhileInGameSendsNothing() throws Exception {
        useRealControls();
        TestClient host = loginClient("startGh");
        TestClient member = loginClient("startGm");
        String password = createRoom(host);
        joinRoom(password, member, host);
        // ホストが開始ボタンを2回押したときの、2回目と同じ状態にする
        room_list.findByPassword(password).setState(RoomState.IN_GAME);

        // ホストが押すと CM は App にゲームの有無を確かめるので、ゲームがある（200）と答える App を立てる
        BlockingQueue<String> app_requests = new LinkedBlockingQueue<>();
        HttpServer fake_app = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), TestApp.app_port), 0);
        fake_app.createContext("/app/api/games", exchange -> {
            app_requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            byte[] body = "{\"state\":\"PLAYING\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders("GET".equals(exchange.getRequestMethod()) ? 200 : 500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        fake_app.start();
        try {
            host.send("{\"type\":\"START_GAME\"}");
            assertNothingArrived(host);
            member.send("{\"type\":\"START_GAME\"}");
            assertNothingArrived(member, host);
        } finally {
            fake_app.stop(0);
        }
        assertEquals(List.of("GET /app/api/games/" + password), new ArrayList<>(app_requests));
        assertTrue(room_list.findByPassword(password).isInGame());
    }

    @Test
    @DisplayName("START_GAME_Appにつながらなければ全員にGAME_START_FAILEDが1通だけ届く")
    void startGameWhenAppUnreachableSendsOnlyGameStartFailed() throws Exception {
        useRealControls();
        TestClient host = loginClient("startAh");
        TestClient m1 = loginClient("startA1");
        TestClient m2 = loginClient("startA2");
        TestClient m3 = loginClient("startA3");
        String password = createRoom(host);
        joinRoom(password, m1, host);
        joinRoom(password, m2, host, m1);
        joinRoom(password, m3, host, m1, m2);

        host.send("{\"type\":\"START_GAME\"}");

        for (TestClient c : List.of(host, m1, m2, m3)) {
            assertEquals("GAME_START_FAILED", typeOf(c.next()));
        }
        assertNothingArrived(host, m1, m2, m3);
        assertFalse(room_list.findByPassword(password).isInGame());
    }

    @Test
    @DisplayName("START_GAME_ログインしていなければ何も届かず接続は続く")
    void startGameWithoutLoginIsIgnored() throws Exception {
        useRealControls();
        TestClient c = connect();
        c.send("{\"type\":\"START_GAME\"}");
        assertNothingArrived(c); // 処理中に例外が起きていれば ERROR が届く
        assertTrue(comm.isConnected(sessionIdOf(c)));
    }

    @Test
    @DisplayName("ROOM_DISSOLVED_ホストがLEAVE_ROOMすると解散の理由と合言葉が届く")
    void dissolvedByLeaveRoomCarriesReasonAndPassword() throws Exception {
        useRealControls();
        TestClient host = loginClient("dissolveLh");
        TestClient member = loginClient("dissolveLm");
        String password = createRoom(host);
        joinRoom(password, member, host);

        host.send("{\"type\":\"LEAVE_ROOM\"}");

        assertEquals("LEFT_ROOM", typeOf(host.next()));
        assertDissolved(member.next(), password);
    }

    @Test
    @DisplayName("ROOM_DISSOLVED_ホストが切断すると解散の理由と合言葉が届く")
    void dissolvedByHostDisconnectCarriesReasonAndPassword() throws Exception {
        useRealControls();
        TestClient host = loginClient("dissolveDh");
        TestClient member = loginClient("dissolveDm");
        String password = createRoom(host);
        joinRoom(password, member, host);

        host.abort();

        assertDissolved(member.next(), password);
    }

    // ------------------------------------------------------------------
    // 送信
    // ------------------------------------------------------------------

    @Test
    @DisplayName("sendMessageToSession_ログイン前の接続に届く")
    void sendMessageToSessionDeliversBeforeLogin() throws Exception {
        TestClient c = connect();
        TestClient other = connect();

        assertTrue(comm.sendMessageToSession(c.session_id, comm.createMessage("REPLY", null)));
        assertEquals("REPLY", c.next().get("type").getAsString());
        assertNull(other.poll(200));
        assertFalse(comm.sendMessageToSession(null, "{}"));
        assertFalse(comm.sendMessageToSession("unknown", "{}"));
        assertThrows(IllegalArgumentException.class, () -> comm.sendMessageToSession(c.session_id, null));
    }

    @Test
    @DisplayName("sendMessage_ユーザに届く")
    void sendMessageDeliversToUser() throws Exception {
        TestClient c = connect();
        LoginUser alice = loginAs("alice", c);
        String msg = comm.createMessage(ClientManagementCommunication.ROOM_UPDATED,
                Map.of("password", "1234", "members", List.of("alice")));
        assertTrue(comm.sendMessage(alice, msg));
        JsonObject received = c.next();
        assertEquals("ROOM_UPDATED", received.get("type").getAsString());
        assertEquals("alice", received.getAsJsonObject("data").getAsJsonArray("members").get(0).getAsString());
    }

    @Test
    @DisplayName("sendMessage_別のユーザには届かない")
    void sendMessageDoesNotDeliverToOtherUser() throws Exception {
        TestClient a = connect();
        TestClient b = connect();
        LoginUser alice = loginAs("alice", a);
        loginAs("bob", b);
        assertTrue(comm.sendMessage(alice, comm.createMessage(ClientManagementCommunication.LEFT_ROOM, null)));
        assertEquals("LEFT_ROOM", a.next().get("type").getAsString());
        assertNull(b.poll(300));
    }

    @Test
    @DisplayName("sendMessage_同じユーザへ同時に送っても全部届く")
    void sendMessageConcurrentToSameUserDeliversAll() throws Exception {
        TestClient c = connect();
        LoginUser alice = loginAs("alice", c);
        int count = 200;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < count; i++) {
                int n = i;
                results.add(pool.submit(() -> {
                    start.await();
                    return comm.sendMessage(alice, comm.createMessage("N", Map.of("n", n)));
                }));
            }
            start.countDown();
            for (Future<Boolean> r : results) {
                assertTrue(r.get(10, TimeUnit.SECONDS));
            }
        }
        for (int i = 0; i < count; i++) {
            assertEquals("N", c.next().get("type").getAsString());
        }
    }

    @Test
    @DisplayName("sendMessage_切断したユーザにはfalse")
    void sendMessageReturnsFalseForDisconnectedUser() throws Exception {
        TestClient c = connect();
        LoginUser alice = loginAs("alice", c);
        c.close();
        awaitDisconnected(c.session_id);
        assertFalse(comm.sendMessage(alice, "{}"));
    }

    // ------------------------------------------------------------------
    // 切断
    // ------------------------------------------------------------------

    @Test
    @DisplayName("正常に閉じると切断処理が1回呼ばれる")
    void normalCloseCallsDisconnectOnce() throws Exception {
        TestClient c = connect();
        String id = sessionIdOf(c);
        c.close();
        awaitDisconnected(id);
        assertNoMoreDisconnect(id);
        assertFalse(comm.isConnected(id));
    }

    @Test
    @DisplayName("想定外の切断でも切断処理が1回呼ばれる")
    void abnormalCloseCallsDisconnectOnce() throws Exception {
        TestClient c = connect();
        String id = sessionIdOf(c);
        c.abort(); // close フレームを送らずに TCP を切る（アプリの強制終了に相当）
        awaitDisconnected(id);
        assertNoMoreDisconnect(id);
        assertFalse(comm.isConnected(id));
    }

    @Test
    @DisplayName("切断処理で例外が起きてもサーバは動き続ける")
    void serverKeepsRunningWhenDisconnectHandlerThrows() throws Exception {
        comm.throw_on_disconnect = true;
        TestClient a = connect();
        String id = sessionIdOf(a);
        a.close();
        awaitDisconnected(id);
        TestClient b = connect();
        LoginUser bob = loginAs("bob", b);
        assertTrue(comm.sendMessage(bob, comm.createMessage("PING", null)));
        assertEquals("PING", b.next().get("type").getAsString());
    }

    // ------------------------------------------------------------------
    // 応答の確認
    // ------------------------------------------------------------------

    @Test
    @DisplayName("ping_応答する相手は時刻が更新され応答しない相手だけが時間切れで切断される")
    void pingUpdatesRespondingClientAndTimesOutSilentClient() throws Exception {
        // 応答しない相手：Socket で WebSocket の接続だけして、届いた ping を読んでも pong を返さない
        try (Socket silent = new Socket("127.0.0.1", port)) {
            silent.setSoTimeout(5000);
            silent.getOutputStream().write(("GET " + ClientManagementCommunication.WEBSOCKET_PATH + " HTTP/1.1\r\n"
                    + "Host: 127.0.0.1:" + port + "\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            String silent_id = comm.opened_sessions.poll(5, TimeUnit.SECONDS);
            assertNotNull(silent_id);
            StringBuilder header = new StringBuilder();
            while (header.indexOf("\r\n\r\n") < 0) {
                int b = silent.getInputStream().read();
                assertTrue(b >= 0, "接続の途中で切れました");
                header.append((char) b);
            }
            // 応答する相手：JDK のクライアント（ブラウザと同じで、pong を自動で返す）
            TestClient responding = connect();
            String responding_id = sessionIdOf(responding);
            long silent_before = comm.getLastResponseNanos(silent_id);
            long responding_before = comm.getLastResponseNanos(responding_id);

            comm.sendPings();

            assertEquals(0x89, silent.getInputStream().read(), "ping が届くはず");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (comm.getLastResponseNanos(responding_id) == responding_before && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(comm.getLastResponseNanos(responding_id) > responding_before, "pong で時刻が更新されるはず");
            assertEquals(silent_before, comm.getLastResponseNanos(silent_id));

            // 応答しない相手だけが、ちょうど時間切れになる時刻
            comm.closeTimedOutConnections(silent_before
                    + TimeUnit.SECONDS.toNanos(ClientManagementCommunication.RESPONSE_TIMEOUT_SECONDS));
            awaitDisconnected(silent_id);
            assertFalse(comm.isConnected(silent_id));
            assertTrue(comm.isConnected(responding_id));
            assertNoMoreDisconnect(silent_id);
        }
    }

    @Test
    @DisplayName("応答の確認_Beanになるとデーモンスレッド1本で動いている")
    void keepAliveRunsOnOneDaemonThreadWhenBean() {
        List<Thread> threads = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals(ClientManagementCommunication.KEEP_ALIVE_THREAD_NAME)).toList();
        assertEquals(1, threads.size());
        assertTrue(threads.get(0).isDaemon());
    }

    // ------------------------------------------------------------------
    // 補助
    // ------------------------------------------------------------------

    private String wsUrl() {
        return "ws://127.0.0.1:" + port + ClientManagementCommunication.WEBSOCKET_PATH;
    }

    private TestClient connect() throws Exception {
        TestClient c = new TestClient();
        c.ws = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create(wsUrl()), c)
                .get(5, TimeUnit.SECONDS);
        clients.add(c);
        c.session_id = comm.opened_sessions.poll(5, TimeUnit.SECONDS);
        return c;
    }

    private static String sessionIdOf(TestClient c) {
        assertNotNull(c.session_id);
        return c.session_id;
    }

    /** 本物の Control をつなぎ、記録の代わりに本物の処理をするようにする */
    private void useRealControls() {
        room_list = new RoomList();
        AccountControl account_control = new AccountControl(login_user_list, comm);
        RoomControl room_control = new RoomControl(room_list, comm);
        comm.setAccountControl(account_control);
        comm.setRoomControl(room_control);
        comm.setDisconnectControl(new DisconnectControl(login_user_list, account_control, room_control));
        comm.use_real_handlers = true;
    }

    /** アカウントを作り、新しい接続からログインする。アカウントはテストの間で残るので、テストごとに違う名前を使う */
    private TestClient loginClient(String user_name) throws Exception {
        assertTrue(comm.saveAccount(user_name, "pass1"));
        TestClient c = connect();
        login(c, user_name);
        return c;
    }

    private static void login(TestClient c, String user_name) throws Exception {
        c.send("{\"type\":\"LOGIN\",\"data\":{\"userName\":\"" + user_name + "\",\"password\":\"pass1\"}}");
        assertEquals("LOGIN_SUCCESS", typeOf(c.next()));
    }

    /** @return 作ったルームの合言葉 */
    private static String createRoom(TestClient host) throws Exception {
        host.send("{\"type\":\"CREATE_ROOM\"}");
        JsonObject updated = host.next();
        assertEquals("ROOM_UPDATED", typeOf(updated));
        return updated.getAsJsonObject("data").get("roomPassword").getAsString();
    }

    /** joiner が参加し、本人と already_in（前からいる人）に届く ROOM_UPDATED を読み捨てる */
    private static void joinRoom(String password, TestClient joiner, TestClient... already_in) throws Exception {
        joiner.send("{\"type\":\"JOIN_ROOM\",\"data\":{\"roomPassword\":\"" + password + "\"}}");
        assertEquals("ROOM_UPDATED", typeOf(joiner.next()));
        for (TestClient c : already_in) {
            assertEquals("ROOM_UPDATED", typeOf(c.next()));
        }
    }

    private static String typeOf(JsonObject message) {
        return message.get("type").getAsString();
    }

    private static void assertStartFailed(JsonObject message, String result, String text) {
        assertEquals("START_FAILED", typeOf(message));
        assertEquals(result, message.getAsJsonObject("data").get("result").getAsString());
        assertEquals(text, message.getAsJsonObject("data").get("message").getAsString());
    }

    private static void assertDissolved(JsonObject message, String password) {
        assertEquals("ROOM_DISSOLVED", typeOf(message));
        JsonObject data = message.getAsJsonObject("data");
        assertEquals(password, data.get("roomPassword").getAsString());
        assertNotNull(data.get("message"), "解散の理由（message）がありません");
        assertEquals("ホストが退出したため、ルームが解散されました。", data.get("message").getAsString());
    }

    /**
     * ここまでに読んでいないメッセージが届いていないことを確かめる。要求を送った接続を先に渡す。
     * 1つの接続のメッセージは順に処理・送信されるので、必ず失敗する LOGIN を送り、次に届くのがその応答なら、間に何も届いていない。
     */
    private static void assertNothingArrived(TestClient... targets) throws Exception {
        for (TestClient c : targets) {
            c.send("{\"type\":\"LOGIN\"}");
            assertEquals("LOGIN_FAILED", typeOf(c.next()));
        }
    }

    /** AccountControl.login の代わりに、テストで直接ログイン状態にする */
    private LoginUser loginAs(String user_name, TestClient c) {
        LoginUser user = new LoginUser(user_name, sessionIdOf(c));
        assertTrue(login_user_list.add(user));
        return user;
    }

    /** そのセッションの切断処理が呼ばれるまで待つ（前のテストの後片付けで切れた分は読み飛ばす） */
    private void awaitDisconnected(String session_id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            String id = comm.disconnected.poll(100, TimeUnit.MILLISECONDS);
            if (session_id.equals(id)) {
                return;
            }
        }
        fail("切断処理が呼ばれませんでした：" + session_id);
    }

    /** 同じセッションの切断処理が2回目に呼ばれないことを確かめる */
    private void assertNoMoreDisconnect(String session_id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        while (System.nanoTime() < deadline) {
            String id = comm.disconnected.poll(50, TimeUnit.MILLISECONDS);
            assertNotEquals(session_id, id, "切断処理が2回呼ばれました");
        }
    }

    /** JDK 標準の WebSocket クライアントで作ったテスト用クライアント */
    private static class TestClient implements WebSocket.Listener {
        WebSocket ws;
        String session_id;
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket web_socket) {
            web_socket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket web_socket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                messages.add(buffer.toString());
                buffer.setLength(0);
            }
            web_socket.request(1);
            return null;
        }

        void send(String text) throws Exception {
            ws.sendText(text, true).get(5, TimeUnit.SECONDS);
        }

        JsonObject next() throws InterruptedException {
            String text = messages.poll(5, TimeUnit.SECONDS);
            assertNotNull(text, "メッセージが届きませんでした");
            return JsonParser.parseString(text).getAsJsonObject();
        }

        String poll(long millis) throws InterruptedException {
            return messages.poll(millis, TimeUnit.MILLISECONDS);
        }

        void close() throws Exception {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
        }

        void abort() {
            if (ws != null) {
                ws.abort();
            }
        }
    }
}
