package jp.ac.shibaura_it.client.communication;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.client.boundaries.Boundary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * サーバとの WebSocket 通信（クラス図 ClientCommunication）。
 * <p>
 * クライアント管理サーバ（CM）とアプリケーションサーバ（App）の2つと通信する。
 * App へは、CM から GAME_STARTED が届いたときに自動で接続する（UC007）。このとき CM との接続は切らない。
 * 送信先は type で決まるので、Boundary は相手のサーバを気にせず {@link #sendMessage(String)} を呼べばよい。
 * <pre>
 * ClientCommunication cc = new ClientCommunication(ClientCommunication.DEFAULT_SERVER_URL);
 * cc.setBoundary(boundary);
 * cc.connect();
 * cc.setUserName("taro");   // ログインに成功したとき
 * cc.sendMessage("{\"type\":\"CREATE_ROOM\",\"data\":{}}");
 * </pre>
 *
 * <h2>受信したときに Boundary を呼ぶ内容</h2>
 * reloadScreen の data には、受信した JSON をそのまま（type も含めて）渡す。
 * Boundary は type を見て、どの部品を更新するかを決める。呼び出しは Swing のスレッド（EDT）で行う。
 * <pre>
 * CM  ROOM_UPDATED       reloadScreen("room", data)
 *     JOIN_FAILED        reloadScreen("join", data)
 *     LEFT_ROOM          screenTransition("menu")
 *     ROOM_DISSOLVED     reloadScreen("menu", data)
 *     GAME_STARTED       （App に接続して JOIN を送る）
 *     GAME_START_FAILED  reloadScreen("room", data)
 * App JOINED             screenTransition("battle")
 *     STATE・NOTICE      reloadScreen("battle", data)
 *     RESULT             reloadScreen("result", data)
 *     ERROR              reloadScreen(表示中の画面, data)
 *     CLOSED             reloadScreen("room", data)
 * </pre>
 * 接続が切れたときなど、このクラスで起きたエラーも App と同じ {"type":"ERROR","message":"..."} の形で渡す。
 *
 * <h2>判断待ちのところ</h2>
 * 新規登録・ログイン・ログアウト・戦績確認・ゲーム開始不可（人数不足）の応答は、CM が送る type が決まっていない。
 * 決まったら {@link #receiveMessage(String)} に case を足す（今はログに出して無視する）。
 */
public class ClientCommunication {

    private static final Logger LOG = LoggerFactory.getLogger(ClientCommunication.class);

    /** CM の接続先（同じパソコンで動かすとき） */
    public static final String DEFAULT_SERVER_URL = "ws://localhost:8080/lobby/ws";

    /** App へ送る type（AppCommunication が受け付けるもの）。これ以外は CM へ送る */
    private static final Set<String> APP_TYPES = Set.of("PLAY", "PASS", "SELECT", "ABILITY", "CONTINUE");

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    // ---- 画面の名前（シーケンス図の screenTransition・reloadScreen の引数） ----
    private static final String START = "start";
    private static final String MENU = "menu";
    private static final String JOIN = "join";
    private static final String ROOM = "room";
    private static final String BATTLE = "battle";
    private static final String RESULT = "result";

    private final HttpClient http_client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();

    /** CM の接続先 */
    private final String server_url;
    /** CM との接続。つながっていなければ null */
    private volatile WebSocket web_socket;
    /** CM 接続の世代。切断後に到着した接続コールバックを無効にする */
    private long lobby_attempt;
    /** CM とつながっているか */
    private volatile boolean is_connected;

    /** App との接続。ゲーム中でなければ null */
    private volatile WebSocket app_web_socket;
    /** App 接続の世代。切断後に到着した接続コールバックを無効にする */
    private long app_attempt;
    /** App の ERROR を表示する画面（room・battle・result のどれか） */
    private volatile String game_screen = ROOM;

    private volatile Boundary boundary;
    /** ログイン中のユーザ名。App への JOIN に使う */
    private volatile String user_name;
    /** 認証済みセッションID。App への JOIN に使う */
    private volatile String session_id;

    /** 送信の順番待ち。WebSocket は前の送信が終わる前に次を送ると例外になるため、1つずつ送る */
    private CompletableFuture<?> send_queue = CompletableFuture.completedFuture(null);

    /** @param server_url CM の接続先（例：ws://localhost:8080/lobby/ws） */
    public ClientCommunication(String server_url) {
        if (server_url == null || server_url.isBlank()) {
            throw new IllegalArgumentException("server_url は空にできません");
        }
        this.server_url = server_url;
    }

    /** 受信したメッセージを渡す画面を設定する。connect の前に呼ぶ */
    public void setBoundary(Boundary boundary) {
        this.boundary = boundary;
    }

    /** ログイン中のユーザ名を設定する。ログインに成功したときに呼ぶ（App への JOIN に必要） */
    public void setUserName(String user_name) {
        this.user_name = user_name;
    }

    /** 認証済みセッションIDを設定する。ログインに成功したときに呼ぶ（App への JOIN に必要） */
    public void setSessionId(String session_id) {
        this.session_id = session_id;
    }

    /** @return CM とつながっていれば true */
    public boolean isConnected() {
        return is_connected;
    }

    // ==================== 接続・切断 ====================

    /**
     * CM に接続する。接続できるまで（最大5秒）待つ。すでに接続していれば何もしない。
     *
     * @throws IOException 接続できなかったとき
     */
    public void connect() throws IOException {
        long attempt;
        synchronized (this) {
            if (is_connected) {
                return;
            }
            attempt = ++lobby_attempt;
        }
        try {
            open(server_url, new LobbyListener(attempt)).join();
        } catch (CompletionException | IllegalArgumentException e) {
            throw new IOException("クライアント管理サーバに接続できませんでした：" + server_url, e);
        }
    }

    /** CM と App の両方から切断する。アプリケーションを終了するときに呼ぶ */
    public void disconnect() {
        WebSocket lobby;
        WebSocket app;
        synchronized (this) {
            ++lobby_attempt;
            ++app_attempt;
            lobby = web_socket;
            app = app_web_socket;
            // 先に null にしておくと、このあとの onClose は「想定外の切断」として扱われない
            web_socket = null;
            app_web_socket = null;
            is_connected = false;
            game_screen = ROOM;
        }
        close(app);
        close(lobby);
    }

    /** App に接続する（UC007 の接続指示を受け取ったとき） */
    private void connectApp(JsonObject data) {
        String ws_url = getString(data, "wsUrl");
        String room_code = getString(data, "roomPassword");
        String game_token = getString(data, "gameToken");
        if (ws_url == null || room_code == null || game_token == null || user_name == null) {
            LOG.error("App に接続するための情報が足りません（wsUrl={}, roomPassword={}, gameToken={}, user_name={}）",
                    ws_url, room_code, game_token == null ? null : "[redacted]", user_name);
            showError(ROOM, "ゲームに接続できませんでした。");
            return;
        }
        JsonObject join = new JsonObject();
        join.addProperty("type", "JOIN");
        join.addProperty("roomCode", room_code);
        join.addProperty("userName", user_name);
        join.addProperty("sessionId", session_id);
        join.addProperty("gameToken", game_token);

        long attempt;
        synchronized (this) {
            attempt = ++app_attempt;
            game_screen = ROOM;
        }
        try {
            open(ws_url, new AppListener(join.toString(), attempt)).whenComplete((socket, e) -> {
                if (e != null) {
                    synchronized (ClientCommunication.this) {
                        if (attempt != app_attempt) {
                            return;
                        }
                    }
                    LOG.error("App に接続できませんでした（{}）", ws_url, e);
                    showError(ROOM, "ゲームに接続できませんでした。");
                }
            });
        } catch (IllegalArgumentException e) {
            LOG.error("App の URL が正しくありません（{}）", ws_url, e);
            showError(ROOM, "ゲームに接続できませんでした。");
        }
    }

    private CompletableFuture<WebSocket> open(String url, WebSocket.Listener listener) {
        return http_client.newWebSocketBuilder().connectTimeout(CONNECT_TIMEOUT).buildAsync(URI.create(url), listener);
    }

    private void close(WebSocket socket) {
        if (socket != null) {
            // 送信待ちのメッセージを送り終えてから閉じる
            enqueue(() -> socket.sendClose(WebSocket.NORMAL_CLOSURE, ""));
        }
    }

    // ==================== 送信 ====================

    /**
     * サーバにメッセージを送る。type が PLAY・PASS・SELECT・ABILITY・CONTINUE なら App、それ以外は CM に送る。
     * 送り終わるのを待たずに戻る。
     *
     * @param msg 送る JSON。CM へは {"type":"JOIN_ROOM","data":{...}}、App へは {"type":"PLAY","cards":["S3"]} の形
     * @throws IllegalArgumentException JSON でないとき、type がないとき
     * @throws IllegalStateException    送り先のサーバとつながっていないとき
     */
    public void sendMessage(String msg) {
        JsonObject json = parse(msg);
        if (json == null) {
            throw new IllegalArgumentException("type のある JSON を渡してください");
        }
        String type = getString(json, "type");
        boolean to_app = APP_TYPES.contains(type);
        WebSocket socket = to_app ? app_web_socket : web_socket;
        if (socket == null) {
            throw new IllegalStateException((to_app ? "アプリケーションサーバ" : "クライアント管理サーバ")
                    + "に接続していないため送信できません：" + type);
        }
        send(socket, msg, type);
    }

    private void send(WebSocket socket, String msg, String type) {
        // パスワードが入っていることがあるので、ログには type だけを出す
        LOG.info("送信：{}", type);
        enqueue(() -> socket.sendText(msg, true));
    }

    /** 前の送信が終わってから（失敗していても）次を送る */
    private synchronized void enqueue(Supplier<CompletableFuture<WebSocket>> action) {
        send_queue = send_queue.handle((result, e) -> null)
                .thenCompose(ignored -> action.get())
                .whenComplete((result, e) -> {
                    if (e != null) {
                        LOG.warn("送信に失敗しました：{}", e.toString());
                    }
                });
    }

    // ==================== 受信 ====================

    /**
     * 受信したメッセージを type ごとに振り分け、Boundary に画面の更新を依頼する。
     * CM と App の type は重ならないので、まとめて扱う。
     *
     * @param message 受信した JSON
     */
    public void receiveMessage(String message) {
        JsonObject json = parse(message);
        if (json == null) {
            LOG.warn("形式が正しくないメッセージを無視しました");
            return;
        }
        String type = getString(json, "type");
        LOG.info("受信：{}", type);
        switch (type) {
            // ---- CM から ----
            case "ROOM_UPDATED", "GAME_START_FAILED" -> reload(ROOM, message);
            case "JOIN_FAILED" -> reload(JOIN, message);
            case "LEFT_ROOM" -> transition(MENU);
            case "ROOM_DISSOLVED" -> reload(MENU, message);
            case "GAME_STARTED" -> connectApp(
                    json.get("data") instanceof JsonObject data ? data : new JsonObject());

            // ---- App から ----
            case "JOINED" -> {
                game_screen = BATTLE;
                transition(BATTLE);
            }
            case "STATE" -> {
                // RESULT の直後にも STATE が届く。表示すると結果画面が消えるので、続行の選択待ちの間は無視する
                if (!isTrue(json, "waitingContinue")) {
                    game_screen = BATTLE;
                    reload(BATTLE, message);
                }
            }
            case "NOTICE" -> reload(BATTLE, message);
            case "RESULT" -> {
                game_screen = RESULT;
                reload(RESULT, message);
            }
            case "ERROR" -> {
                if (ROOM.equals(game_screen)) {
                    // JOIN を断られた。このあと App が接続を閉じるので、想定外の切断として扱わないようにする
                    app_web_socket = null;
                }
                reload(game_screen, message);
            }
            case "CLOSED" -> {
                WebSocket app = app_web_socket;
                app_web_socket = null;
                close(app);
                reload(screenAfterGame(), message);
            }
            default -> LOG.warn("対応していない type です：{}", type);
        }
    }

    /** ゲームが終わったあとの画面。ゲーム中に CM との接続が切れていたら、ログインからやり直す */
    private String screenAfterGame() {
        game_screen = ROOM;
        return is_connected ? ROOM : START;
    }

    private void onLobbyClosed(WebSocket socket) {
        if (socket != web_socket) {
            return; // disconnect で切ったか、すでに処理済み
        }
        web_socket = null;
        is_connected = false;
        LOG.warn("クライアント管理サーバとの接続が切れました");
        // ゲーム中は App とつながっていれば続けられるので、終わるまで画面は変えない
        if (app_web_socket == null) {
            showError(START, "サーバとの接続が切れました。");
        }
    }

    private void onAppClosed(WebSocket socket) {
        if (socket != app_web_socket) {
            return;
        }
        app_web_socket = null;
        LOG.warn("アプリケーションサーバとの接続が切れました");
        showError(screenAfterGame(), "ゲームとの接続が切れました。");
    }

    // ==================== Boundary の呼び出し ====================

    private void reload(String screen, String data) {
        callBoundary(b -> b.reloadScreen(screen, data));
    }

    private void transition(String destination) {
        callBoundary(b -> b.screenTransition(destination));
    }

    private void showError(String screen, String message) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "ERROR");
        json.addProperty("message", message);
        reload(screen, json.toString());
    }

    /** 受信は通信のスレッドで行われるので、画面の操作は EDT に任せる（届いた順に実行される） */
    private void callBoundary(Consumer<Boundary> action) {
        Boundary target = boundary;
        if (target == null) {
            LOG.warn("setBoundary が呼ばれていないため、画面に反映できません");
            return;
        }
        SwingUtilities.invokeLater(() -> action.accept(target));
    }

    // ==================== 補助 ====================

    /** type が文字列の JSON オブジェクトなら返す。それ以外は null */
    private static JsonObject parse(String text) {
        if (text == null) {
            return null;
        }
        try {
            return JsonParser.parseString(text) instanceof JsonObject json && getString(json, "type") != null ? json : null;
        } catch (JsonParseException e) {
            return null;
        }
    }

    private static String getString(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static boolean isTrue(JsonObject json, String key) {
        return "true".equals(getString(json, key));
    }

    /** CM・App に共通の受信処理。長いメッセージは分かれて届くので、最後まで集めてから receiveMessage に渡す */
    private abstract class Listener implements WebSocket.Listener {

        private final StringBuilder buffer = new StringBuilder();

        abstract void closed(WebSocket socket);

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence part, boolean last) {
            buffer.append(part);
            if (last) {
                String message = buffer.toString();
                buffer.setLength(0);
                try {
                    receiveMessage(message);
                } catch (RuntimeException e) {
                    // 例外が外に出ると接続が切れるため、ここで止める
                    LOG.error("受信したメッセージの処理中に例外が発生しました", e);
                }
            }
            socket.request(1); // 次のメッセージを受け取る
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int status_code, String reason) {
            closed(socket);
            return null;
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            LOG.warn("通信エラー：{}", error.toString());
            closed(socket);
        }
    }

    private class LobbyListener extends Listener {
        private final long attempt;

        LobbyListener(long attempt) {
            this.attempt = attempt;
        }

        @Override
        public void onOpen(WebSocket socket) {
            synchronized (ClientCommunication.this) {
                if (attempt != lobby_attempt) {
                    close(socket);
                    return;
                }
                web_socket = socket;
                is_connected = true;
                socket.request(1);
            }
        }

        @Override
        void closed(WebSocket socket) {
            onLobbyClosed(socket);
        }
    }

    private class AppListener extends Listener {
        private final String join_message;
        private final long attempt;

        AppListener(String join_message, long attempt) {
            this.join_message = join_message;
            this.attempt = attempt;
        }

        @Override
        public void onOpen(WebSocket socket) {
            synchronized (ClientCommunication.this) {
                if (attempt != app_attempt) {
                    close(socket);
                    return;
                }
                app_web_socket = socket;
                send(socket, join_message, "JOIN"); // 接続したら最初に必ず送る
                socket.request(1);
            }
        }

        @Override
        void closed(WebSocket socket) {
            onAppClosed(socket);
        }
    }
}