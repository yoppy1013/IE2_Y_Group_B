package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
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
 * CM の起動クラスはまだないので、テスト用の設定 {@link TestApp} で、起動クラスがするはずのこと
 * （{@code @EnableWebSocket} と Bean の作成）だけを行う。Control の呼び出しは判断待ちなので、
 * テスト用の子クラス {@link RecordingCommunication} で「どこに振り分けられたか」を記録して確かめる。
 */
@SpringBootTest(classes = ClientManagementCommunicationWebSocketTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClientManagementCommunicationWebSocketTest {

    /** CM の起動クラスの代わり。このテストのクラスだけを読み込む（他のサーバの Bean は混ざらない） */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableWebSocket
    static class TestApp {
        @Bean
        LoginUserList loginUserList() {
            return new LoginUserList();
        }

        @Bean
        RecordingCommunication clientManagementCommunication(LoginUserList login_user_list) {
            return new RecordingCommunication(login_user_list);
        }
    }

    /** 振り分け先を記録するテスト用の子クラス */
    static class RecordingCommunication extends ClientManagementCommunication {
        final BlockingQueue<String> opened_sessions = new LinkedBlockingQueue<>();
        final BlockingQueue<String> calls = new LinkedBlockingQueue<>();
        final BlockingQueue<String> disconnected = new LinkedBlockingQueue<>();
        volatile boolean throw_on_create;
        volatile boolean throw_on_disconnect;

        RecordingCommunication(LoginUserList login_user_list) {
            super(null, login_user_list);
        }

        void reset() {
            opened_sessions.clear();
            calls.clear();
            disconnected.clear();
            throw_on_create = false;
            throw_on_disconnect = false;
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
            calls.add("CREATE_ROOM:" + login_user.getUserName() + ":" + data);
        }

        @Override
        protected void onJoinRoom(LoginUser login_user, JsonObject data) {
            calls.add("JOIN_ROOM:" + login_user.getUserName() + ":" + data);
        }

        @Override
        protected void onLeaveRoom(LoginUser login_user, JsonObject data) {
            calls.add("LEAVE_ROOM:" + login_user.getUserName() + ":" + data);
        }

        @Override
        protected void onDisconnect(String session_id) {
            disconnected.add(session_id);
            if (throw_on_disconnect) {
                throw new IllegalStateException("テスト用の例外");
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

    @BeforeEach
    void setUp() {
        // Spring のコンテキスト（サーバ）はテストの間で共有されるので、前のテストの状態を消す
        comm.reset();
        for (LoginUser user : login_user_list.getAll()) {
            login_user_list.remove(user);
        }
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
    @DisplayName("receiveMessage_処理で例外が起きても接続は続く")
    void receiveMessageKeepsConnectionWhenHandlerThrows() throws Exception {
        TestClient c = connect();
        loginAs("alice", c);
        comm.throw_on_create = true;
        c.send("{\"type\":\"CREATE_ROOM\"}");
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
