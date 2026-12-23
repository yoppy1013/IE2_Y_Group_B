package jp.ac.shibaura_it.clientmanagement.communication;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.control.ResultControl;
import jp.ac.shibaura_it.clientmanagement.databaseserver.ResultData;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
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

    @Test
    @DisplayName("LEAVE_ROOM_退出処理後に本人へ LEFT_ROOM を返す")
    void leaveRoomAcknowledgesAfterLeaving() throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("s1");
        when(session.isOpen()).thenReturn(true);
        AtomicReference<String> sent_message = new AtomicReference<>();
        doAnswer(invocation -> {
            sent_message.set(((TextMessage) invocation.getArgument(0)).getPayload());
            return null;
        }).when(session).sendMessage(any());

        LoginUser user = new LoginUser("alice", "s1");
        assertTrue(login_user_list.add(user));
        RoomControl room_control = mock(RoomControl.class);
        comm.setRoomControl(room_control);
        comm.afterConnectionEstablished(session);

        comm.receiveMessage("s1", "{\"type\":\"LEAVE_ROOM\"}");

        assertNotNull(sent_message.get());
        JsonObject response = JsonParser.parseString(sent_message.get()).getAsJsonObject();
        assertEquals(ClientManagementCommunication.LEFT_ROOM, response.get("type").getAsString());
        assertTrue(response.getAsJsonObject("data").entrySet().isEmpty());
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(room_control, session);
        order.verify(room_control).leaveRoom(user);
        order.verify(session).sendMessage(any());
    }

    @Test
    @DisplayName("receiveMessage_処理の例外を知らせるERRORを送れなくても例外を外に出さず接続を切らない")
    void receiveMessageDoesNotThrowWhenErrorCannotBeSent() throws Exception {
        assertTrue(login_user_list.add(new LoginUser("alice", "s1")));
        RoomControl room_control = mock(RoomControl.class);
        when(room_control.createRoom(any())).thenThrow(new IllegalStateException("テスト用の例外"));
        comm.setRoomControl(room_control);
        for (Exception failure : List.of(new IOException("送信失敗"), new IllegalArgumentException("想定外の送信失敗"))) {
            WebSocketSession session = mock(WebSocketSession.class);
            when(session.getId()).thenReturn("s1");
            when(session.isOpen()).thenReturn(true);
            doAnswer(invocation -> {
                throw failure;
            }).when(session).sendMessage(any());
            comm.afterConnectionEstablished(session);

            assertDoesNotThrow(() -> comm.receiveMessage("s1", "{\"type\":\"CREATE_ROOM\"}"));

            verify(session).sendMessage(any());
            verify(session, never()).close(any());
            verify(session, never()).close();
        }
    }

    @Test
    @DisplayName("GET_RESULTS_保存済みの役職を履歴に含める")
    void getResultsIncludesSavedRole() {
        ResultControl result_control = mock(ResultControl.class);
        when(result_control.getResults("alice")).thenReturn(List.of(
                new ResultData("1234", 1, "2026-12-20 10:00:00", "alice", "FUGO", 2, "B")));
        AtomicReference<String> sent_message = new AtomicReference<>();
        ClientManagementCommunication recording = new ClientManagementCommunication(null, login_user_list) {
            @Override
            public boolean sendMessage(LoginUser user, String message) {
                sent_message.set(message);
                return true;
            }
        };
        recording.setResultControl(result_control);
        recording.onGetResults(new LoginUser("alice", "s1"));

        JsonObject response = JsonParser.parseString(sent_message.get()).getAsJsonObject();
        assertEquals(ClientManagementCommunication.GET_RESULTS_RESULT, response.get("type").getAsString());
        JsonObject row = response.getAsJsonObject("data").getAsJsonArray("results").get(0).getAsJsonObject();
        assertEquals("B", row.get("role").getAsString());
        assertEquals(2, row.get("order").getAsInt());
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
    @DisplayName("maskForLog_パスワードとゲーム接続トークンを伏せて合言葉は残す")
    void maskForLogMasksPasswordButKeepsRoomPassword() {
        String in = "{\"type\":\"LOGIN\",\"data\":{\"userName\":\"alice\",\"password\":\"p\\\"w\","
                + "\"userPassword\" : \"x\",\"roomPassword\":\"1234\",\"gameToken\":\"secret-token\"}}";
        String out = ClientManagementCommunication.maskForLog(in);
        // 解析してから JSON に戻すので、キーと値のあいだの空白は詰まる
        assertEquals("{\"type\":\"LOGIN\",\"data\":{\"userName\":\"alice\",\"password\":\"***\","
                + "\"userPassword\":\"***\",\"roomPassword\":\"1234\",\"gameToken\":\"***\"}}", out);
        assertNull(ClientManagementCommunication.maskForLog(null));
    }

    @Test
    @DisplayName("maskForLog_Unicodeエスケープしたキーも伏せる")
    void maskForLogMasksUnicodeEscapedKey() {
        String in = "{\"type\":\"LOGIN\",\"data\":{\"\\u0070assword\":\"secret\"}}";
        String out = ClientManagementCommunication.maskForLog(in);
        assertFalse(out.contains("secret"), out);
        assertEquals("{\"type\":\"LOGIN\",\"data\":{\"password\":\"***\"}}", out);
    }

    @Test
    @DisplayName("maskForLog_解析できない入力は本文をまったく出さない")
    void maskForLogHidesWholeBodyWhenUnparseable() {
        String in = "{\"type\":\"LOGIN\",\"data\":{\"password\":\"secret"; // 値の閉じ引用符が欠けている
        String out = ClientManagementCommunication.maskForLog(in);
        assertFalse(out.contains("secret"), out);
        assertEquals("（解析できない本文：" + in.length() + "文字）", out);
        // 閉じかっこが欠けているだけでも出さない
        assertFalse(ClientManagementCommunication.maskForLog("{\"password\":\"secret\"").contains("secret"));
    }

    @Test
    @DisplayName("maskForLog_値が数値やオブジェクトなど文字列以外でも伏せる")
    void maskForLogMasksNonStringValues() {
        String in = "{\"password\":1234,\"userPassword\":{\"a\":\"secret1\"},\"newPassword\":[\"secret2\"],"
                + "\"oldPassword\":null,\"xPassword\":true}";
        assertEquals("{\"password\":\"***\",\"userPassword\":\"***\",\"newPassword\":\"***\","
                + "\"oldPassword\":\"***\",\"xPassword\":\"***\"}", ClientManagementCommunication.maskForLog(in));
    }

    @Test
    @DisplayName("maskForLog_キーの大文字小文字を問わず伏せる")
    void maskForLogMasksKeysIgnoringCase() {
        String in = "{\"PASSWORD\":\"s1\",\"userPassword\":\"s2\",\"UserPASSWORD\":\"s3\",\"Password\":\"s4\"}";
        assertEquals("{\"PASSWORD\":\"***\",\"userPassword\":\"***\",\"UserPASSWORD\":\"***\",\"Password\":\"***\"}",
                ClientManagementCommunication.maskForLog(in));
        // password で終わらないキーは伏せない
        assertEquals("{\"passwordHint\":\"h\",\"pass\":\"p\"}",
                ClientManagementCommunication.maskForLog("{\"passwordHint\":\"h\",\"pass\":\"p\"}"));
    }

    @Test
    @DisplayName("maskForLog_入れ子のオブジェクトと配列の中も伏せる")
    void maskForLogMasksInsideNestedObjectsAndArrays() {
        String in = "{\"a\":[{\"password\":\"s1\"},{\"b\":{\"userPassword\":\"s2\"}}],"
                + "\"c\":[[{\"PASSWORD\":\"s3\",\"keep\":\"k\"}]]}";
        assertEquals("{\"a\":[{\"password\":\"***\"},{\"b\":{\"userPassword\":\"***\"}}],"
                + "\"c\":[[{\"PASSWORD\":\"***\",\"keep\":\"k\"}]]}", ClientManagementCommunication.maskForLog(in));
        // 一番外が配列でも伏せる
        assertEquals("[{\"password\":\"***\"}]", ClientManagementCommunication.maskForLog("[{\"password\":\"s\"}]"));
    }

    @Test
    @DisplayName("maskForLog_合言葉のroomPasswordは伏せない")
    void maskForLogKeepsRoomPassword() {
        String in = "{\"type\":\"JOIN_ROOM\",\"data\":{\"roomPassword\":\"1234\",\"nested\":{\"roomPassword\":5678}}}";
        assertEquals(in, ClientManagementCommunication.maskForLog(in));
        assertTrue(ClientManagementCommunication.isSecretKey("password"));
        assertFalse(ClientManagementCommunication.isSecretKey(ClientManagementCommunication.KEY_ROOM_PASSWORD));
    }

    @Test
    @DisplayName("maskForLog_伏せるものがなければ内容は変わらない（キーの順番と値を保つ）")
    void maskForLogKeepsJsonWithoutSecretsUnchanged() {
        String in = "{\"type\":\"ROOM_UPDATED\",\"data\":{\"z\":1.50,\"members\":[\"b\",\"a\"],\"a\":\"あ<=>&'\\\"\","
                + "\"n\":null,\"t\":false,\"big\":12345678901234567890,\"e\":{}}}";
        assertEquals(in, ClientManagementCommunication.maskForLog(in));
    }

    @Test
    @DisplayName("maskForLog_入れ子が深すぎる入力は本文を出さず例外にもならない")
    void maskForLogHidesBodyWhenNestedTooDeep() {
        // 100 段：Gson は解析できるが、伏せ字でたどる上限（64）を超える
        String in = "[".repeat(100) + "{\"password\":\"secret\"}" + "]".repeat(100);
        String out = assertDoesNotThrow(() -> ClientManagementCommunication.maskForLog(in));
        assertEquals("（解析できない本文：" + in.length() + "文字）", out);
        // 5000 段：Gson の解析の段階で失敗する
        String deeper = "[".repeat(5000) + "\"secret\"" + "]".repeat(5000);
        assertFalse(assertDoesNotThrow(() -> ClientManagementCommunication.maskForLog(deeper)).contains("secret"));
        // 上限より浅ければふつうに出す
        String shallow = "[".repeat(10) + "1" + "]".repeat(10);
        assertEquals(shallow, ClientManagementCommunication.maskForLog(shallow));
    }

    @Test
    @DisplayName("ログ_受信・送信・Appへの要求のどれでもパスワードがログに残らない")
    void logsNeverContainPasswordsOnAnyPath() throws Exception {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Logger logger = (Logger) LoggerFactory.getLogger(ClientManagementCommunication.class);
        Level old_level = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addAppender(appender);
        try {
            // 受信：Unicode エスケープしたキー、閉じ引用符が欠けた入力（形式の検証より前にログに出る）
            comm.receiveMessage("s1", "{\"type\":\"LOGIN\",\"data\":{\"\\u0070assword\":\"secret\","
                    + "\"gameToken\":\"secret-token\"}}");
            comm.receiveMessage("s1", "{\"type\":\"LOGIN\",\"data\":{\"password\":\"secret");

            // 送信：成功したとき
            WebSocketSession raw = mock(WebSocketSession.class);
            when(raw.getId()).thenReturn("s2");
            when(raw.isOpen()).thenReturn(true);
            comm.afterConnectionEstablished(raw);
            assertTrue(comm.sendMessage(new LoginUser("alice", "s2"),
                    "{\"type\":\"X\",\"data\":{\"PASSWORD\":123,\"gameToken\":\"secret-token\"}}"));
            // 送信：送れなかったとき（送信先がない）
            assertFalse(comm.sendMessage(new LoginUser("bob", "none"), "{\"type\":\"X\",\"data\":{\"password\":\"secret\"}}"));

            // App への要求：送る本文と、返ってきた本文（成功・失敗）
            fake_app.createContext("/app/ok", ex -> reply(ex, 201,
                    "{\"userPassword\":\"secret\",\"gameToken\":\"secret-token\"}"));
            fake_app.createContext("/app/ng", ex -> reply(ex, 409, "{\"password\":\"secret\"}"));
            comm.sendRequest("/ok", "{\"password\":\"secret\",\"gameToken\":\"secret-token\"}");
            IOException e = assertThrows(IOException.class, () -> comm.sendRequest("/ng", Map.of("password", "secret")));
            assertFalse(e.getMessage().contains("secret"), e.getMessage());
            assertFalse(appender.list.stream().anyMatch(event -> event.getFormattedMessage().contains("secret-token")));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(old_level);
        }

        List<String> messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        for (String m : messages) {
            assertFalse(m.contains("secret"), "パスワードがログに残っています：" + m);
        }
        // それぞれの箇所が実際にログを出したうえで伏せていることも確かめる
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("受信") && m.contains("\"password\":\"***\"")), messages.toString());
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("受信") && m.contains("解析できない本文")), messages.toString());
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("送信（") && m.contains("\"PASSWORD\":\"***\"")), messages.toString());
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("送信先がありません") && m.contains("***")), messages.toString());
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("App へ要求") && m.contains("***")), messages.toString());
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("App から応答") && m.contains("***")), messages.toString());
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
