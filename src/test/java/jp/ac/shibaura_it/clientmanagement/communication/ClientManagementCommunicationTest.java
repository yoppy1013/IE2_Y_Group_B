package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WebSocket サーバを起動せずに確かめられる部分（メッセージの組み立て、ログの伏せ字、App への REST 要求）のテスト。
 * WebSocket の送受信は {@link ClientManagementCommunicationWebSocketTest} で確かめる。
 */
class ClientManagementCommunicationTest {

    private LoginUserList login_user_list;
    private ClientManagementCommunication comm;
    private HttpServer fake_app;

    @BeforeEach
    void setUp() throws Exception {
        fake_app = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fake_app.start();
        login_user_list = new LoginUserList();
        comm = new ClientManagementCommunication(
                "http://127.0.0.1:" + fake_app.getAddress().getPort() + "/app", login_user_list);
    }

    @AfterEach
    void tearDown() {
        fake_app.stop(0);
    }

    @Test
    @DisplayName("constructor_loginUserListがnullなら例外")
    void constructorRejectsNullLoginUserList() {
        assertThrows(IllegalArgumentException.class, () -> new ClientManagementCommunication(null, null));
    }

    @Test
    @DisplayName("websocketのパスは決定どおり")
    void webSocketPathIsLobbyWs() {
        assertEquals("/lobby/ws", ClientManagementCommunication.WEBSOCKET_PATH);
    }

    // ------------------------------------------------------------------
    // メッセージの組み立て
    // ------------------------------------------------------------------

    @Test
    @DisplayName("createMessage_typeとdataの形にする")
    void createMessageBuildsTypeAndData() {
        assertEquals("{\"type\":\"LEFT_ROOM\",\"data\":{}}", comm.createMessage("LEFT_ROOM", null));
        assertEquals("{\"type\":\"X\",\"data\":{\"s\":\"a=b<c>&'あ\"}}",
                comm.createMessage("X", Map.of("s", "a=b<c>&'あ")));
        assertThrows(IllegalArgumentException.class, () -> comm.createMessage(" ", null));
        assertThrows(IllegalArgumentException.class, () -> comm.createMessage(null, null));
    }

    @Test
    @DisplayName("createMessage_dataがJSONのオブジェクトにならなければ例外")
    void createMessageRejectsNonObjectData() {
        // 班で決めた形 {"type":..., "data":{...}} から外れたメッセージを作らせない
        assertThrows(IllegalArgumentException.class,
                () -> comm.createMessage(ClientManagementCommunication.JOIN_FAILED, "FULL"));
        assertThrows(IllegalArgumentException.class, () -> comm.createMessage("X", 3));
        assertThrows(IllegalArgumentException.class, () -> comm.createMessage("X", List.of("a")));
        // 結果コードは Map に入れれば送れる
        assertEquals("{\"type\":\"JOIN_FAILED\",\"data\":{\"result\":\"FULL\"}}",
                comm.createMessage(ClientManagementCommunication.JOIN_FAILED, Map.of("result", "FULL")));
        // JsonObject もそのまま使える
        JsonObject data = new JsonObject();
        data.addProperty("n", 1);
        assertEquals("{\"type\":\"X\",\"data\":{\"n\":1}}", comm.createMessage("X", data));
    }

    @Test
    @DisplayName("createMessage_ROOM_UPDATEDに合言葉とメンバー名を入れられる")
    void createMessageRoomUpdatedWithPasswordAndMemberNames() {
        LoginUser host = new LoginUser("host", "s0");
        Room room = new Room("1234", host);
        room.addMember(new LoginUser("u1", "s1"));
        String msg = comm.createMessage(ClientManagementCommunication.ROOM_UPDATED,
                Map.of("password", room.getPassword(), "members", room.getMemberNames()));
        JsonObject json = JsonParser.parseString(msg).getAsJsonObject();
        assertEquals("ROOM_UPDATED", json.get("type").getAsString());
        JsonObject data = json.getAsJsonObject("data");
        assertEquals("1234", data.get("password").getAsString());
        assertEquals("host", data.getAsJsonArray("members").get(0).getAsString());
        assertEquals("u1", data.getAsJsonArray("members").get(1).getAsString());
    }

    @Test
    @DisplayName("createMessage_RoomやLoginUserをそのまま入れると例外")
    void createMessageRejectsRoomOrLoginUser() {
        LoginUser host = new LoginUser("host", "s0");
        Room room = new Room("1234", host);
        assertThrows(IllegalArgumentException.class, () -> comm.createMessage("X", room));
        assertThrows(IllegalArgumentException.class, () -> comm.createMessage("X", host));
        // 入れ子の中に紛れていても止まる（無限ループにならない）
        assertThrows(IllegalArgumentException.class,
                () -> comm.createMessage("X", Map.of("members", room.getMembers())));
        // LoginUser を継承したクラスでも止まる
        LoginUser sub = new LoginUser("sub", "s9") { };
        assertThrows(IllegalArgumentException.class, () -> comm.createMessage("X", List.of(sub)));
    }

    // ------------------------------------------------------------------
    // 送信（接続がない場合）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("sendMessage_接続のないユーザやnullにはfalse")
    void sendMessageReturnsFalseForUnconnectedOrNullUser() {
        assertFalse(comm.sendMessage(new LoginUser("gone", "no-such-session"), "{}"));
        assertFalse(comm.sendMessage(null, "{}"));
        assertEquals(0, comm.getConnectionCount());
        assertFalse(comm.isConnected("no-such-session"));
        assertFalse(comm.isConnected(null));
    }

    @Test
    @DisplayName("sendMessage_msgがnullなら例外")
    void sendMessageNullMsgThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> comm.sendMessage(new LoginUser("alice", "s1"), null));
    }

    // ------------------------------------------------------------------
    // 送信（応答の遅いクライアント）
    // 本物の TCP で「詰まった状態」を作ると時間がかかり不安定なので、送信で止まる偽のセッションを使う
    // ------------------------------------------------------------------

    /** sendMessage を呼ぶと release が開くまで止まる偽のセッションをつないだ状態にする */
    private WebSocketSession connectBlockingSession(String session_id, CountDownLatch entered, CountDownLatch release)
            throws Exception {
        WebSocketSession raw = mock(WebSocketSession.class);
        when(raw.getId()).thenReturn(session_id);
        when(raw.isOpen()).thenReturn(true);
        doAnswer(invocation -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            return null;
        }).when(raw).sendMessage(any());
        comm.afterConnectionEstablished(raw);
        return raw;
    }

    @Test
    @DisplayName("sendMessage_送信が詰まっていても他のスレッドは待たずに戻りあとで届く")
    void sendMessageDoesNotBlockOtherThreadsWhenStalled() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        WebSocketSession raw = connectBlockingSession("slow", entered, release);
        LoginUser slow = new LoginUser("slow", "slow");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            try {
                Future<Boolean> first = pool.submit(() -> comm.sendMessage(slow, "{\"n\":1}"));
                assertTrue(entered.await(5, TimeUnit.SECONDS));

                // 1通目が止まっている間に、別のスレッド（ここではテストのスレッド）から送っても待たされない
                long started = System.nanoTime();
                assertTrue(comm.sendMessage(slow, "{\"n\":2}"));
                assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(1), "送信が詰まった相手に待たされました");

                release.countDown();
                assertTrue(first.get(5, TimeUnit.SECONDS));
                // 積んでおいた2通目は、1通目を送ったスレッドが続けて送る
                verify(raw, timeout(5000).times(2)).sendMessage(any());
                verify(raw, never()).close(any());
            } finally {
                release.countDown(); // close() がタスクの終わりを待つ前に、止めている送信を進める
            }
        }
    }

    @Test
    @DisplayName("sendMessage_詰まったままためられる量を超えたら接続を閉じてfalse")
    void sendMessageClosesSessionWhenBufferLimitExceeded() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        WebSocketSession raw = connectBlockingSession("slow", entered, release);
        LoginUser slow = new LoginUser("slow", "slow");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            try {
                pool.submit(() -> comm.sendMessage(slow, "{\"n\":1}"));
                assertTrue(entered.await(5, TimeUnit.SECONDS));

                String big = "{\"s\":\"" + "x".repeat(600 * 1024) + "\"}"; // ためられる量（512KB）を超える
                assertFalse(comm.sendMessage(slow, big));
                verify(raw).close(CloseStatus.SESSION_NOT_RELIABLE);
            } finally {
                release.countDown(); // close() がタスクの終わりを待つ前に、止めている送信を進める
            }
        }
    }

    @Test
    @DisplayName("receiveMessage_接続していないセッションIDでも例外にならない")
    void receiveMessageIgnoresUnknownSessionId() {
        // Spring を通さずに直接呼んでも落ちない（不正な入力・未ログイン・未対応の type）
        assertDoesNotThrow(() -> comm.receiveMessage("s1", "JSONではない"));
        assertDoesNotThrow(() -> comm.receiveMessage("s1", "{\"type\":\"CREATE_ROOM\"}"));
        assertDoesNotThrow(() -> comm.receiveMessage("s1", "{\"type\":\"NO_SUCH\"}"));
        assertDoesNotThrow(() -> comm.receiveMessage("s1", null));
    }

    // ------------------------------------------------------------------
    // REST：CM → App
    // ------------------------------------------------------------------

    @Test
    @DisplayName("sendRequest_JSONをPOSTして応答の本文を返す")
    void sendRequestPostsJsonAndReturnsBody() throws Exception {
        AtomicReference<String> received_body = new AtomicReference<>();
        AtomicReference<String> received_type = new AtomicReference<>();
        AtomicReference<String> received_method = new AtomicReference<>();
        fake_app.createContext("/app/api/games", ex -> {
            received_method.set(ex.getRequestMethod());
            received_type.set(ex.getRequestHeaders().getFirst("Content-Type"));
            received_body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, 201, "{\"roomCode\":\"1234\",\"wsUrl\":\"ws://x/app/game\"}");
        });
        String body = comm.sendRequest("/api/games",
                Map.of("roomCode", "1234", "members", List.of("あいう", "b")));
        assertEquals("{\"roomCode\":\"1234\",\"wsUrl\":\"ws://x/app/game\"}", body);
        assertEquals("POST", received_method.get());
        assertTrue(received_type.get().startsWith("application/json"));
        JsonObject sent = JsonParser.parseString(received_body.get()).getAsJsonObject();
        assertEquals("あいう", sent.getAsJsonArray("members").get(0).getAsString());
    }

    @Test
    @DisplayName("sendRequest_パスの区切りの有無を吸収する")
    void sendRequestHandlesSlashBetweenBaseAndEndpoint() throws Exception {
        fake_app.createContext("/app/api/games", ex -> reply(ex, 200, "ok"));
        assertEquals("ok", comm.sendRequest("api/games", null));
        ClientManagementCommunication slash = new ClientManagementCommunication(
                "http://127.0.0.1:" + fake_app.getAddress().getPort() + "/app/", login_user_list);
        assertEquals("ok", slash.sendRequest("/api/games", null));
    }

    @Test
    @DisplayName("sendRequest_2xx以外ならIOException")
    void sendRequestNon2xxThrowsIOException() {
        fake_app.createContext("/app/fail", ex -> reply(ex, 409, "{\"error\":\"x\"}"));
        assertThrows(IOException.class, () -> comm.sendRequest("/fail", null));
    }

    @Test
    @DisplayName("sendRequest_Appに接続できなければIOException")
    void sendRequestUnreachableAppThrowsIOException() throws Exception {
        ClientManagementCommunication no_app =
                new ClientManagementCommunication("http://127.0.0.1:" + freePort(), login_user_list);
        assertThrows(IOException.class, () -> no_app.sendRequest("/api/games", null));
    }

    @Test
    @DisplayName("sendRequest_URL未設定ならIOException")
    void sendRequestMissingUrlThrowsIOException() {
        ClientManagementCommunication no_url = new ClientManagementCommunication(null, login_user_list);
        assertThrows(IOException.class, () -> no_url.sendRequest("/api/games", null));
    }

    @Test
    @DisplayName("sendRequest_URLの形式が正しくなければIOException")
    void sendRequestMalformedUrlThrowsIOException() {
        // 呼び出し側は IOException だけを受けて returnToWaiting すればよいことを確かめる
        ClientManagementCommunication no_scheme = new ClientManagementCommunication("localhost:8081/app", login_user_list);
        assertThrows(IOException.class, () -> no_scheme.sendRequest("/api/games", null));
        ClientManagementCommunication ftp = new ClientManagementCommunication("ftp://127.0.0.1/app", login_user_list);
        assertThrows(IOException.class, () -> ftp.sendRequest("/api/games", null));
        assertThrows(IOException.class, () -> comm.sendRequest("/api/games/合 言葉", null));
    }

    @Test
    @DisplayName("sendRequest_文字列の本文はそのまま送る")
    void sendRequestSendsStringBodyAsIs() throws Exception {
        AtomicReference<String> received_body = new AtomicReference<>();
        fake_app.createContext("/app/api/games", ex -> {
            received_body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, 201, "{}");
        });
        String json = "{\"roomCode\":\"1234\",\"host\":\"あ\",\"members\":[\"あ\",\"b\"]}";
        comm.sendRequest("/api/games", json);
        // 二重に包まれて "\"{...}\"" にならない
        assertEquals(json, received_body.get());
        assertTrue(JsonParser.parseString(received_body.get()).isJsonObject());
    }

    @Test
    @DisplayName("sendRequest_JsonObjectの本文も送れる")
    void sendRequestSendsJsonObjectBody() throws Exception {
        AtomicReference<String> received_body = new AtomicReference<>();
        fake_app.createContext("/app/api/games", ex -> {
            received_body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, 201, "{}");
        });
        JsonObject body = new JsonObject();
        body.addProperty("roomCode", "1234");
        comm.sendRequest("/api/games", body);
        assertEquals("{\"roomCode\":\"1234\"}", received_body.get());
    }

    @Test
    @DisplayName("sendRequest_本文にRoomを入れると例外")
    void sendRequestRejectsRoomInBody() {
        Room room = new Room("1234", new LoginUser("host", "s0"));
        assertThrows(IllegalArgumentException.class, () -> comm.sendRequest("/api/games", room));
    }

    // ------------------------------------------------------------------
    // ログ
    // ------------------------------------------------------------------

    @Test
    @DisplayName("maskForLog_パスワードだけ伏せて合言葉は残す")
    void maskForLogMasksPasswordButKeepsRoomPassword() {
        String in = "{\"type\":\"LOGIN\",\"data\":{\"userName\":\"alice\",\"password\":\"p\\\"w\","
                + "\"userPassword\" : \"x\",\"roomPassword\":\"1234\"}}";
        String out = ClientManagementCommunication.maskForLog(in);
        assertEquals("{\"type\":\"LOGIN\",\"data\":{\"userName\":\"alice\",\"password\":\"***\","
                + "\"userPassword\" : \"***\",\"roomPassword\":\"1234\"}}", out);
        // JSON として壊れていても伏せる
        assertEquals("{\"password\":\"***\"", ClientManagementCommunication.maskForLog("{\"password\":\"abc\""));
        assertNull(ClientManagementCommunication.maskForLog(null));
    }

    // ------------------------------------------------------------------
    // 補助
    // ------------------------------------------------------------------

    private static void reply(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }
}
