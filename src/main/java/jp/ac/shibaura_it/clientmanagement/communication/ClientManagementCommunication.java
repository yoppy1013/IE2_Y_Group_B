package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import jp.ac.shibaura_it.clientmanagement.control.AccountControl;
import jp.ac.shibaura_it.clientmanagement.control.ClientManagementText;
import jp.ac.shibaura_it.clientmanagement.control.DisconnectControl;
import jp.ac.shibaura_it.clientmanagement.control.ResultControl;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.databaseserver.DataAccessException;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * クライアント管理サーバ（CM）の通信を受け持つクラス（Spring の WebSocketHandler）。
 * <ul>
 *   <li>クライアントとの WebSocket 通信（受信して type ごとに振り分ける・送信する）</li>
 *   <li>切断の検知（正常な切断も、想定外の切断も1回だけ通知する）</li>
 *   <li>アプリケーションサーバ（App）への REST 要求（UC007 の sendRequest）</li>
 * </ul>
 *
 * <h2>Spring への登録</h2>
 * このクラスは {@link WebSocketConfigurer} も実装していて、Bean にすると自分を {@value #WEBSOCKET_PATH} に登録する。
 * CM の起動クラス（または設定クラス）では、{@code @EnableWebSocket} を付けて、このクラスの Bean を1つ作るだけでよい。
 * <pre>
 * &#64;Configuration
 * &#64;EnableWebSocket
 * public class XxxConfig {
 *     &#64;Bean
 *     public LoginUserList loginUserList() { return new LoginUserList(); }
 *
 *     &#64;Bean
 *     public ClientManagementCommunication clientManagementCommunication(LoginUserList login_user_list) {
 *         return new ClientManagementCommunication("http://localhost:8081/app", login_user_list);
 *     }
 * }
 * </pre>
 * 接続先は {@code ws://<CMのアドレス>:8080/lobby/ws}（ポート 8080、context-path なし。ポートは起動クラスの server.port で決まる）。
 *
 * <h2>Control の呼び出し</h2>
 * 受信したメッセージは、type ごとに Control（AccountControl・RoomControl・ResultControl・DisconnectControl）に振り分ける。
 * Control は {@link #setControls} で渡す（ClientManagementConfig が行う）。
 * Control を渡していないとき（単体テストなど）は、これまでどおりログに出すだけにする。
 *
 * <h2>まだ決まっていないところ</h2>
 * <ol>
 *   <li>接続元（Origin）の制限。突合までは制限しない。</li>
 * </ol>
 *
 * <h2>メッセージの形式</h2>
 * <pre>{"type":"JOIN_ROOM","data":{...}}</pre>
 */
public class ClientManagementCommunication extends TextWebSocketHandler implements WebSocketConfigurer {

    private static final Logger LOG = LoggerFactory.getLogger(ClientManagementCommunication.class);

    /** クライアントが接続する WebSocket のパス */
    public static final String WEBSOCKET_PATH = "/lobby/ws";

    /** メッセージの type（班で決定済みのもの） */
    public static final String CREATE_ROOM = "CREATE_ROOM";
    public static final String JOIN_ROOM = "JOIN_ROOM";
    public static final String LEAVE_ROOM = "LEAVE_ROOM";
    public static final String ROOM_UPDATED = "ROOM_UPDATED";
    public static final String JOIN_FAILED = "JOIN_FAILED";
    public static final String LEFT_ROOM = "LEFT_ROOM";
    public static final String ROOM_DISSOLVED = "ROOM_DISSOLVED";

    /** 新規登録（UC001。クライアント → CM、ログイン前でも受け付ける）。data：{"userName","password"} */
    public static final String SIGN_UP = "SIGN_UP";
    /** ログイン（UC002。クライアント → CM、ログイン前でも受け付ける）。data：{"userName","password"} */
    public static final String LOGIN = "LOGIN";
    /** ログアウト（UC003。クライアント → CM） */
    public static final String LOGOUT = "LOGOUT";
    /** ゲーム開始（UC007。ホストのクライアント → CM） */
    public static final String START_GAME = "START_GAME";
    /** 戦績確認（UC008。クライアント → CM） */
    public static final String GET_RESULTS = "GET_RESULTS";

    /** CM → クライアントの返事。data：{"result":"SUCCESS" または失敗の理由, "message":"画面に出す文言"} */
    public static final String SIGN_UP_RESULT = "SIGN_UP_RESULT";
    /** data：{"result","message","userName"} */
    public static final String LOGIN_RESULT = "LOGIN_RESULT";
    /** data：{"result","message"} */
    public static final String LOGOUT_RESULT = "LOGOUT_RESULT";
    /** ゲームが始まった（メンバー全員へ）。data：{"roomCode","wsUrl","sessionId"}。受け取ったら App に接続して JOIN を送る */
    public static final String GAME_STARTED = "GAME_STARTED";
    /** ゲームを開始できなかった（ホストへ）。data：{"result","message"} */
    public static final String START_FAILED = "START_FAILED";
    /** 戦績（UC008）。data：{"result", ResultControl.getResults の中身} */
    public static final String RESULTS = "RESULTS";
    /** 操作できなかった理由。data：{"result","message"} */
    public static final String ERROR = "ERROR";

    /** JOIN_ROOM・ROOM_UPDATED の data の中のルームID（合言葉）のキー名 */
    public static final String KEY_ROOM_PASSWORD = "roomPassword";

    /** App への REST 要求のタイムアウト */
    private static final Duration REST_TIMEOUT = Duration.ofSeconds(5);

    /** 1つのセッションへの送信にかけてよい時間（ミリ秒）。超えたらそのセッションを閉じる */
    private static final int SEND_TIME_LIMIT_MILLIS = 10_000;

    /** 1つのセッションに送りきれずにためておける量（バイト）。超えたらそのセッションを閉じる */
    private static final int SEND_BUFFER_SIZE_LIMIT = 512 * 1024;

    /** ログで伏せた値の代わりに出す文字列 */
    private static final String MASKED_VALUE = "***";

    /**
     * ログ用に伏せ字にするとき、たどる JSON の入れ子の深さの上限。
     * これより深いものは本文を出さない（極端に深い入れ子でスタックがあふれないように）。
     */
    private static final int MASK_MAX_DEPTH = 64;

    // ---- 設計図の属性 ----
    // 設計図の connection（DB への接続）は、databaseserver パッケージの DatabaseServerCommunication が持つ

    /** App の REST の基準 URL（例：http://localhost:8081/app） */
    private final String app_server_url;

    private final HttpClient http_client;

    // ---- 実装のために追加した属性 ----

    /** セッションIDから LoginUser を探すため（UC004〜006 の findBySessionId）。AccountControl と同じものを渡す */
    private final LoginUserList login_user_list;

    /** 受信したメッセージの振り分け先（{@link #setControls} で渡す。渡していなければ null） */
    private volatile AccountControl account_control;
    private volatile RoomControl room_control;
    private volatile ResultControl result_control;
    private volatile DisconnectControl disconnect_control;

    /** セッションID → WebSocket のセッション（接続中のものだけ） */
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    /**
     * Room・LoginUser は互いを参照しているため、そのまま JSON にすると無限に続く。
     * 入れ子の中に紛れていても気づけるよう、変換しようとした時点で例外にする。
     */
    private final Gson gson = new GsonBuilder()
            .registerTypeHierarchyAdapter(Room.class, (JsonSerializer<Room>) (src, type, context) -> {
                throw entityNotSerializable("Room");
            })
            .registerTypeHierarchyAdapter(LoginUser.class, (JsonSerializer<LoginUser>) (src, type, context) -> {
                throw entityNotSerializable("LoginUser");
            })
            .disableHtmlEscaping() // = や < を Unicode エスケープに変えず、そのまま送る
            .create();

    /**
     * @param app_server_url  App の REST の基準 URL（例：http://localhost:8081/app）。App へ要求を送らないなら null でもよい
     * @param login_user_list ログイン中のユーザの一覧（AccountControl と同じインスタンスを渡す）
     * @throws IllegalArgumentException login_user_list が null のとき
     */
    public ClientManagementCommunication(String app_server_url, LoginUserList login_user_list) {
        if (login_user_list == null) {
            throw new IllegalArgumentException("login_user_list は null にできません");
        }
        this.app_server_url = app_server_url;
        this.login_user_list = login_user_list;
        this.http_client = HttpClient.newBuilder()
                // 既定の HTTP/2 だと App 側のサーバによっては相性が出るので 1.1 に固定する
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(REST_TIMEOUT)
                .build();
    }

    /**
     * 受信したメッセージの振り分け先を渡す（ClientManagementConfig が起動時に1回呼ぶ）。
     * Control も送信のためにこのクラスを使うので、コンストラクタではなく後から渡す。
     */
    public void setControls(AccountControl account_control, RoomControl room_control,
                            ResultControl result_control, DisconnectControl disconnect_control) {
        this.account_control = account_control;
        this.room_control = room_control;
        this.result_control = result_control;
        this.disconnect_control = disconnect_control;
    }

    // ------------------------------------------------------------------
    // Spring への登録
    // ------------------------------------------------------------------

    /**
     * 自分を {@value #WEBSOCKET_PATH} の WebSocketHandler として登録する。
     * {@code @EnableWebSocket} があると、Spring がこのクラスの Bean を見つけて呼ぶ。
     */
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // クライアントはブラウザの JavaScript（ClientMain が http://<アドレス>:8082 で配る画面）で、
        // そのページから接続してくるため、Spring の既定（同じオリジンだけ許可）では接続できない。
        // 許可する接続元を http://<アドレス>:8082 などに絞るかは班の判断待ちなので、突合までは絞らずにすべて許可する。
        // （Cookie などブラウザが自動で付ける認証情報は使わず、接続ごとにログインするので、
        //   別のサイトのページから接続されても、そのページの作者が自分で直接接続するのと同じことしかできない）
        registry.addHandler(this, WEBSOCKET_PATH).setAllowedOrigins("*");
    }

    // ------------------------------------------------------------------
    // 受信（Spring から呼ばれる）
    // ------------------------------------------------------------------

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // 複数のスレッドから同時に送っても安全なように包む。
        // 応答の遅いクライアントがいても、送る側のスレッドはバッファに積んで先に戻れる
        // （時間・量の上限を超えたら、そのセッションを閉じる）
        sessions.put(session.getId(),
                new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MILLIS, SEND_BUFFER_SIZE_LIMIT));
        LOG.info("接続：{}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        receiveMessage(session.getId(), message.getPayload());
    }

    /**
     * クライアントからのメッセージを type ごとに振り分ける（設計図の receiveMessage）。
     * 形式が正しくないメッセージは、返信の形式が決まっていないため、ログに残して無視する。
     * 処理中に例外が起きても、接続は切らずに続ける（Spring は例外が外に出ると接続を閉じるため、ここで止める）。
     *
     * @param session_id 送ってきた接続のセッションID
     * @param message    受信した文字列
     */
    public void receiveMessage(String session_id, String message) {
        LOG.info("受信（{}）：{}", session_id, maskForLog(message));

        JsonObject envelope = parseEnvelope(message);
        if (envelope == null) {
            LOG.warn("形式が正しくないため無視しました（{}）", session_id);
            return;
        }
        String type = envelope.get("type").getAsString();
        JsonObject data = envelope.has("data") && envelope.get("data").isJsonObject()
                ? envelope.getAsJsonObject("data") : new JsonObject();

        // セッションIDからログインユーザを特定する（ログイン前なら null）
        LoginUser login_user = login_user_list.findBySessionId(session_id);

        try {
            switch (type) {
                // ログイン前でも受け付ける
                case SIGN_UP -> onSignUp(session_id, data);
                case LOGIN -> onLogin(session_id, data);
                // ログインしていないと受け付けない
                case LOGOUT, CREATE_ROOM, JOIN_ROOM, LEAVE_ROOM, START_GAME, GET_RESULTS -> {
                    if (login_user == null) {
                        LOG.warn("ログインしていないセッションからの {} を無視しました（{}）", type, session_id);
                        return;
                    }
                    switch (type) {
                        case LOGOUT -> onLogout(login_user, data);
                        case CREATE_ROOM -> onCreateRoom(login_user, data);
                        case JOIN_ROOM -> onJoinRoom(login_user, data);
                        case LEAVE_ROOM -> onLeaveRoom(login_user, data);
                        case START_GAME -> onStartGame(login_user, data);
                        default -> onGetResults(login_user, data);
                    }
                }
                default -> LOG.warn("対応していない type です：{}（{}）", type, session_id);
            }
        } catch (RuntimeException e) {
            LOG.error("処理中に例外（type={}、{}）", type, session_id, e);
        }
    }

    // ------------------------------------------------------------------
    // type ごとの処理（Control を呼び、本人に返事を送る）
    // ------------------------------------------------------------------

    /** UC001：新規登録。返事は SIGN_UP_RESULT */
    protected void onSignUp(String session_id, JsonObject data) {
        if (account_control == null) {
            LOG.info("SIGN_UP を受信（AccountControl が未設定）：{}", session_id);
            return;
        }
        AccountControl.Result result = account_control.signUp(getString(data, "userName"), getString(data, "password"));
        sendMessageToSession(session_id, createMessage(SIGN_UP_RESULT, resultData(result.result(), result.message())));
    }

    /** UC002：ログイン。返事は LOGIN_RESULT */
    protected void onLogin(String session_id, JsonObject data) {
        if (account_control == null) {
            LOG.info("LOGIN を受信（AccountControl が未設定）：{}", session_id);
            return;
        }
        AccountControl.Result result = account_control.login(
                getString(data, "userName"), getString(data, "password"), session_id);
        Map<String, Object> reply = resultData(result.result(), result.message());
        if (result.isSuccess()) {
            reply.put("userName", result.login_user().getUserName());
        }
        sendMessageToSession(session_id, createMessage(LOGIN_RESULT, reply));
    }

    /** UC003：ログアウト。ルームに入っていれば先に退出させる。返事は LOGOUT_RESULT */
    protected void onLogout(LoginUser login_user, JsonObject data) {
        if (account_control == null || room_control == null) {
            LOG.info("LOGOUT を受信（Control が未設定）：{}", login_user.getUserName());
            return;
        }
        if (login_user.isInRoom()) {
            room_control.leaveRoom(login_user, false);
        }
        account_control.logout(login_user);
        // ログアウトすると login_user_list から消えるので、セッションIDで送る
        sendMessageToSession(login_user.getSessionId(), createMessage(LOGOUT_RESULT, resultData(AccountControl.SUCCESS, "")));
    }

    /** UC004：ルームを作成する。成功したら RoomControl が ROOM_UPDATED を送る */
    protected void onCreateRoom(LoginUser login_user, JsonObject data) {
        if (room_control == null) {
            LOG.info("CREATE_ROOM を受信（RoomControl が未設定）：{}", login_user.getUserName());
            return;
        }
        RoomControl.Result result = room_control.createRoom(login_user);
        if (!result.isSuccess()) {
            sendMessage(login_user, createMessage(ERROR, resultData(result.result(), result.message())));
        }
    }

    /** UC005：ルームに参加する。成功したら RoomControl が ROOM_UPDATED を送る。失敗したら JOIN_FAILED */
    protected void onJoinRoom(LoginUser login_user, JsonObject data) {
        if (room_control == null) {
            LOG.info("JOIN_ROOM を受信（RoomControl が未設定）：{}", login_user.getUserName());
            return;
        }
        RoomControl.Result result = room_control.joinRoom(login_user, getString(data, KEY_ROOM_PASSWORD));
        if (!result.isSuccess()) {
            sendMessage(login_user, createMessage(JOIN_FAILED, resultData(result.result(), result.message())));
        }
    }

    /** UC006：ルームから退出する。本人には LEFT_ROOM。ホストが退出したら、他のメンバーに RoomControl が ROOM_DISSOLVED を送る */
    protected void onLeaveRoom(LoginUser login_user, JsonObject data) {
        if (room_control == null) {
            LOG.info("LEAVE_ROOM を受信（RoomControl が未設定）：{}", login_user.getUserName());
            return;
        }
        RoomControl.Result result = room_control.leaveRoom(login_user, false);
        if (result.isSuccess()) {
            sendMessage(login_user, createMessage(LEFT_ROOM, null));
        } else {
            sendMessage(login_user, createMessage(ERROR, resultData(result.result(), result.message())));
        }
    }

    /** UC007：ゲームを開始する。成功したら RoomControl が全員に GAME_STARTED を送る。失敗したら START_FAILED */
    protected void onStartGame(LoginUser login_user, JsonObject data) {
        if (room_control == null) {
            LOG.info("START_GAME を受信（RoomControl が未設定）：{}", login_user.getUserName());
            return;
        }
        RoomControl.Result result = room_control.startGame(login_user);
        if (!result.isSuccess()) {
            sendMessage(login_user, createMessage(START_FAILED, resultData(result.result(), result.message())));
        }
    }

    /** UC008：戦績を確認する。返事は RESULTS */
    protected void onGetResults(LoginUser login_user, JsonObject data) {
        if (result_control == null) {
            LOG.info("GET_RESULTS を受信（ResultControl が未設定）：{}", login_user.getUserName());
            return;
        }
        Map<String, Object> reply;
        try {
            reply = resultData(AccountControl.SUCCESS, "");
            reply.putAll(result_control.getResults(login_user.getUserName()));
        } catch (DataAccessException e) {
            LOG.warn("戦績を読み込めませんでした（{}）", login_user.getUserName(), e);
            reply = resultData(AccountControl.DB_ERROR, ClientManagementText.STATS_ERROR);
        }
        sendMessage(login_user, createMessage(RESULTS, reply));
    }

    /** {"result":..., "message":...} の data を作る（あとから項目を足せる） */
    private static Map<String, Object> resultData(String result, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("result", result);
        data.put("message", message == null ? "" : message);
        return data;
    }

    /** data から文字列を取り出す。ないとき・文字列でないときは null */
    private static String getString(JsonObject data, String key) {
        JsonElement element = data.get(key);
        return element instanceof JsonPrimitive primitive && primitive.isString() ? primitive.getAsString() : null;
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        // 接続が切れた場合は、このあと Spring が afterConnectionClosed を呼ぶので、ここでは記録だけする
        LOG.warn("通信エラー（{}）：{}", session.getId(), exception.toString());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String session_id = session.getId();
        // remove が null なら、すでに切断処理済み（2回目は処理しない）
        if (sessions.remove(session_id) == null) {
            return;
        }
        LOG.info("切断：{}（{}）", session_id, status);
        try {
            onDisconnect(session_id);
        } catch (RuntimeException e) {
            LOG.error("切断処理中に例外（{}）", session_id, e);
        }
    }

    /**
     * 切断されたとき（正常に閉じた場合も、想定外に切れた場合も）に、1つの接続につき1回だけ呼ばれる。
     * ルームから退出させ（ホストならルームを解散する）、ログアウトさせる（DisconnectControl）。
     */
    protected void onDisconnect(String session_id) {
        if (disconnect_control == null) {
            LOG.info("切断を検知（DisconnectControl が未設定）：{}", session_id);
            return;
        }
        disconnect_control.handleDisconnect(session_id);
    }

    // ------------------------------------------------------------------
    // 送信
    // ------------------------------------------------------------------

    /**
     * ユーザにメッセージを送信する（設計図の sendMessage(msg)。送信先を引数に足した）。
     * 複数のスレッドから同じユーザへ同時に呼んでもよい。
     * <p>
     * 同じユーザへ別のスレッドが送信中のときは、バッファに積んで待たずに戻る（そのスレッドがあとで送る）。
     * そのため true は「送信した、または送信の順番待ちに入れた」という意味。
     * 送りきれない状態が {@value #SEND_TIME_LIMIT_MILLIS} ミリ秒続くか、たまった量が上限を超えたら、
     * そのセッションを閉じて false を返す（このあと切断として扱われる）。
     *
     * @param login_user 送信先
     * @param msg        送る文字列（JSON）。{@link #createMessage(String, Object)} で作れる
     * @return 送信できたら true。送信先が null・接続がない・送信に失敗したら false
     * @throws IllegalArgumentException msg が null のとき
     */
    public boolean sendMessage(LoginUser login_user, String msg) {
        if (msg == null) {
            throw new IllegalArgumentException("msg は null にできません");
        }
        if (login_user == null) {
            return false;
        }
        return sendMessageToSession(login_user.getSessionId(), msg);
    }

    /**
     * セッションIDを指定して送信する（ログイン前の人への返事に使う。SIGN_UP_RESULT・LOGIN_RESULT など）。
     * 戻り値などは {@link #sendMessage(LoginUser, String)} と同じ。
     */
    public boolean sendMessageToSession(String session_id, String msg) {
        if (msg == null) {
            throw new IllegalArgumentException("msg は null にできません");
        }
        WebSocketSession session = session_id == null ? null : sessions.get(session_id);
        if (session == null || !session.isOpen()) {
            LOG.warn("送信先がありません（{}）：{}", session_id, maskForLog(msg));
            return false;
        }
        try {
            // session は ConcurrentWebSocketSessionDecorator なので、同じセッションへ同時に送っても例外にならない
            session.sendMessage(new TextMessage(msg));
            LOG.info("送信（{}）：{}", session_id, maskForLog(msg));
            return true;
        } catch (SessionLimitExceededException e) {
            // 上限を超えると、包んだセッションはそれ以降の送信を黙って捨てるようになるので、ここで閉じて切断として扱わせる
            LOG.warn("送信が詰まったため接続を閉じます（{}）：{}", session_id, e.getMessage());
            closeQuietly(session, e.getStatus());
            return false;
        } catch (IOException | IllegalStateException e) {
            LOG.warn("送信失敗（{}）：{}", session_id, e.toString());
            return false;
        }
    }

    /**
     * {"type":..., "data":...} の形の文字列を作る。
     *
     * @param type メッセージの type（例：ROOM_UPDATED）
     * @param data data に入れるもの（Map、JsonObject、フィールドを持つクラスなど、JSON のオブジェクトになるもの。
     *             null なら {}）。文字列・数値・配列は入れられない（例：結果コードは Map.of("result", "FULL") の形にする）。
     *             Room や LoginUser をそのまま入れると例外になる（getMemberNames() などで値を取り出して入れる）
     * @throws IllegalArgumentException type が空のとき、data が JSON のオブジェクトにならないとき、
     *                                  data に Room・LoginUser が入っているとき
     */
    public String createMessage(String type, Object data) {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("type は空にできません");
        }
        JsonElement data_element = data == null ? null : gson.toJsonTree(data);
        if (data_element == null || data_element.isJsonNull()) {
            data_element = new JsonObject();
        }
        if (!data_element.isJsonObject()) {
            // 班で決めた形 {"type":..., "data":{...}} から外れないようにする
            throw new IllegalArgumentException("data は JSON のオブジェクトにしてください（Map など）：" + data_element);
        }
        JsonObject envelope = new JsonObject();
        envelope.addProperty("type", type);
        envelope.add("data", data_element);
        return gson.toJson(envelope);
    }

    /** @return そのセッションが接続中なら true */
    public boolean isConnected(String session_id) {
        WebSocketSession session = session_id == null ? null : sessions.get(session_id);
        return session != null && session.isOpen();
    }

    /** @return 接続中のセッションの数 */
    public int getConnectionCount() {
        return sessions.size();
    }

    // ------------------------------------------------------------------
    // REST：CM → App（UC007）
    // ------------------------------------------------------------------

    /**
     * App に REST（POST、JSON）で要求を送る（UC007 の sendRequest(endpoint, body)）。
     * App 側の受け口は GameApiController（POST /api/games。応答は 201）。
     *
     * @param endpoint App の基準 URL からのパス（例："/api/games"）
     * @param body     本文に入れるもの。String ならすでに JSON になっているものとしてそのまま送る。
     *                 それ以外（Map、JsonObject など）は JSON に変換して送る。null なら {}
     * @return App が返した本文（2xx のときだけ）
     * @throws IOException              App に要求を届けられなかったとき（URL が未設定・形式が正しくない、
     *                                  接続できない、タイムアウト、2xx 以外の応答）。
     *                                  失敗はすべてこの例外になるので、呼び出し側はこれだけを受けて returnToWaiting すればよい
     * @throws IllegalArgumentException body に Room・LoginUser が入っているとき（呼び出し側の誤り）
     */
    public String sendRequest(String endpoint, Object body) throws IOException {
        // String を gson.toJson に渡すと "\"{...}\"" のように二重に包まれてしまうので、そのまま使う
        String json = body == null ? "{}" : body instanceof String text ? text : gson.toJson(body);
        if (app_server_url == null) {
            throw new IOException("App の URL が設定されていません");
        }
        URI uri;
        HttpRequest request;
        try {
            uri = URI.create(joinUrl(app_server_url, endpoint));
            request = HttpRequest.newBuilder(uri)
                    .timeout(REST_TIMEOUT)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            // URL の形式が正しくない（http:// が抜けている、使えない文字が入っている など）
            throw new IOException("App の URL が正しくありません：" + app_server_url + " + " + endpoint, e);
        }
        LOG.info("App へ要求：{} {}", uri, maskForLog(json));
        try {
            HttpResponse<String> response = http_client.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                // 呼び出し側がこの例外の内容をログに出すことがあるので、本文は伏せ字にしておく
                throw new IOException("App が " + status + " を返しました：" + maskForLog(response.body()));
            }
            LOG.info("App から応答：{} {}", status, maskForLog(response.body()));
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            InterruptedIOException ex = new InterruptedIOException("App への要求が中断されました");
            ex.initCause(e);
            throw ex;
        }
    }

    // ------------------------------------------------------------------
    // 補助
    // ------------------------------------------------------------------

    /** type が文字列で、data が無いか JSON オブジェクトなら返す。それ以外は null。 */
    private static JsonObject parseEnvelope(String message) {
        if (message == null) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(message);
            if (!parsed.isJsonObject()) {
                return null;
            }
            JsonObject envelope = parsed.getAsJsonObject();
            JsonElement type = envelope.get("type");
            if (!(type instanceof JsonPrimitive primitive) || !primitive.isString()) {
                return null;
            }
            JsonElement data = envelope.get("data");
            if (data != null && !data.isJsonNull() && !data.isJsonObject()) {
                return null;
            }
            return envelope;
        } catch (JsonParseException e) {
            return null;
        }
    }

    private static void closeQuietly(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException | RuntimeException e) {
            LOG.warn("接続を閉じられませんでした（{}）：{}", session.getId(), e.toString());
        }
    }

    /**
     * ログ用に、パスワードの値を *** に置き換えた文字列を返す。
     * <ul>
     *   <li>Gson で解析してから、オブジェクトと配列を入れ子の中までたどり、{@link #isSecretKey(String)} に当たるキーの値を
     *       型（文字列・数値・オブジェクト・配列・null など）を問わず "***" にして、JSON の文字列に戻す。
     *       キーは解析したあと（Unicode エスケープを戻したあと）の文字列で判定する。</li>
     *   <li>解析できないとき（閉じ引用符が欠けているなど）と、入れ子が深すぎるときは、本文を出さず、長さだけを返す。</li>
     * </ul>
     * 解析には {@link #parseEnvelope(String)} と同じ JsonParser を使うので、受信の処理が読み取るキーは、ここでも同じように読み取られる。
     *
     * @param json ログに出したい本文
     * @return 伏せ字にした JSON の文字列。解析できなければ「（解析できない本文：N文字）」。json が null なら null
     */
    static String maskForLog(String json) {
        if (json == null) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (maskSecrets(parsed, 0)) {
                return parsed.toString();
            }
        } catch (JsonParseException e) {
            // 解析できない本文は、どこに秘密が入っているか分からないので出さない（下で長さだけを返す）
        }
        return "（解析できない本文：" + json.length() + "文字）";
    }

    /**
     * ログに出すときに値を伏せるキーかどうか。伏せ字の規則はここ1か所で決める。
     * 大文字小文字を問わず password で終わるキー（password、userPassword、PASSWORD など）を伏せる。
     * ただし合言葉のキー {@link #KEY_ROOM_PASSWORD}（roomPassword）は伏せない。
     * <p>
     */
    static boolean isSecretKey(String key) {
        return !KEY_ROOM_PASSWORD.equals(key) && key.toLowerCase(Locale.ROOT).endsWith("password");
    }

    /**
     * element の中の、伏せるキーの値を "***" に置き換える（element をそのまま書き換える）。
     *
     * @return 最後までたどれたら true。入れ子が {@value #MASK_MAX_DEPTH} より深ければ false（途中までしか伏せていない）
     */
    private static boolean maskSecrets(JsonElement element, int depth) {
        if (depth > MASK_MAX_DEPTH) {
            return false;
        }
        if (element.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                if (isSecretKey(entry.getKey())) {
                    entry.setValue(new JsonPrimitive(MASKED_VALUE));
                } else if (!maskSecrets(entry.getValue(), depth + 1)) {
                    return false;
                }
            }
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                if (!maskSecrets(child, depth + 1)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static IllegalArgumentException entityNotSerializable(String name) {
        return new IllegalArgumentException(name
                + " はそのまま送れません。必要な値（ユーザ名の一覧など）を Map などに詰めて渡してください");
    }

    private static String joinUrl(String base, String path) {
        String p = path == null ? "" : path;
        if (base.endsWith("/") && p.startsWith("/")) {
            return base + p.substring(1);
        }
        if (!base.endsWith("/") && !p.isEmpty() && !p.startsWith("/")) {
            return base + "/" + p;
        }
        return base + p;
    }
}
