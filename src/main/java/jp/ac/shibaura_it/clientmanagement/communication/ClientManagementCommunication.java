package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import jp.ac.shibaura_it.clientmanagement.control.AccountControl;
import jp.ac.shibaura_it.clientmanagement.control.DisconnectControl;
import jp.ac.shibaura_it.clientmanagement.control.ResultControl;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.databaseserver.Database;
import jp.ac.shibaura_it.clientmanagement.databaseserver.DatabaseException;
import jp.ac.shibaura_it.clientmanagement.databaseserver.MemoryDatabase;
import jp.ac.shibaura_it.clientmanagement.databaseserver.ResultData;
import jp.ac.shibaura_it.clientmanagement.databaseserver.UserData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;

/**
 * クライアント管理サーバ（CM）の通信を受け持つクラス（Spring の WebSocketHandler）。
 * <ul>
 *   <li>クライアントとの WebSocket 通信（受信して type ごとに振り分ける・送信する）</li>
 *   <li>切断の検知（正常な切断も、想定外の切断も、応答がなくなった接続も、1回だけ通知する）</li>
 *   <li>アプリケーションサーバ（App）への REST 要求（UC007 の sendRequest）</li>
 * </ul>
 *
 * <h2>Spring への登録</h2>
 * このクラスは {@link WebSocketConfigurer} も実装していて、Bean にすると自分を {@value #WEBSOCKET_PATH} に登録する。
 * Bean の作成と {@code @EnableWebSocket} の指定は、起動クラス
 * {@link jp.ac.shibaura_it.clientmanagement.ClientManagementMain} で行っている。
 * <p>
 * 接続先は {@code ws://<CMのアドレス>:8083/lobby/ws}（context-path なし）。ポートの既定値は
 * {@link jp.ac.shibaura_it.clientmanagement.ClientManagementMain#SERVER_PORT} で、起動オプション --server.port で上書きできる。
 *
 * <h2>ほかのクラスとの分担</h2>
 * <ul>
 *   <li>受信したメッセージは、type ごとのメソッド（onCreateRoom など）から Control
 *       （AccountControl・RoomControl・ResultControl）に渡す。切断は DisconnectControl に渡す。
 *       Control は setter で受け取る。渡されていない Control の処理は行わない。</li>
 *   <li>アカウントと戦績の保存は、コンストラクタで受け取る {@link Database} に任せる。</li>
 *   <li>App → CM の REST（戦績の保存・ゲーム終了の通知）は {@link LobbyApiController} が受ける。</li>
 * </ul>
 *
 * <h2>応答がなくなった接続</h2>
 * Wi-Fi 切れ・スリープ・電源断では、切断の通知が届かない。そのため、つながっている全員に WebSocket の ping を定期的に送り、
 * {@value #RESPONSE_TIMEOUT_SECONDS} 秒応答がない接続を切断として扱う（ブラウザは ping に自動で応答する）。
 * この確認は Bean になったときに始まり、サーバの終了時に止まる。{@code new} しただけでは始まらない。
 *
 * <h2>受信処理と切断処理の順番</h2>
 * 同じ接続の受信処理と切断処理は、同時には行わない（{@link Connection}）。同時に行うと、ログインやルーム参加の途中で
 * 切断処理が先に終わり、接続のない人がログイン中のまま、またはルームに入ったまま残ることがあるため。
 *
 * <h2>判断待ちのところ</h2>
 * <ol>
 *   <li>「仮」と書いた type の名前（SIGN_UP など）と、合言葉のキー名（KEY_ROOM_PASSWORD）。今の名前で動いているが、班で決まったら直す。</li>
 *   <li>接続元（Origin）の制限。突合までは制限しない。</li>
 * </ol>
 *
 * <h2>メッセージの形式</h2>
 * <pre>{"type":"JOIN_ROOM","data":{...}}</pre>
 */
public class ClientManagementCommunication extends TextWebSocketHandler
        implements WebSocketConfigurer, InitializingBean, DisposableBean {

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

    /*
     * 仮の type（班でまだ決まっていない。今はこの名前で動いている。名前が決まったら直す）。
     */
    /** 仮：新規登録（UC001。クライアント → CM、ログイン前でも受け付ける） */
    public static final String SIGN_UP = "SIGN_UP";
    /** 仮：ログイン（UC002。クライアント → CM、ログイン前でも受け付ける） */
    public static final String LOGIN = "LOGIN";
    /** 仮：ログアウト（UC003。クライアント → CM） */
    public static final String LOGOUT = "LOGOUT";
    /** 仮：ゲーム開始（UC007。ホストのクライアント → CM） */
    public static final String START_GAME = "START_GAME";
    /** 仮：戦績確認（UC008。クライアント → CM） */
    public static final String GET_RESULTS = "GET_RESULTS";

    public static final String SIGN_UP_SUCCESS = "SIGN_UP_SUCCESS";
    public static final String SIGN_UP_FAILED = "SIGN_UP_FAILED";
    public static final String LOGIN_SUCCESS = "LOGIN_SUCCESS";
    public static final String LOGIN_FAILED = "LOGIN_FAILED";
    public static final String LOGOUT_SUCCESS = "LOGOUT_SUCCESS";
    public static final String GET_RESULTS_RESULT = "GET_RESULTS_RESULT";
    /**
     * 仮：ゲームを開始できない条件だったことを、開始を要求した本人だけに知らせる（UC007 の「開始不可通知」。CM → クライアント）。
     * data は result（結果コード）と message（画面に出す文）。
     * <p>
     * {@link RoomControl#START_FAILED} と文字列は同じだが、意味が違う。あちらは RoomControl.startGame の戻り値（結果コード）で、
     * App でゲームを始められなかったことを表す。そのときに送る type は、この START_FAILED ではなく
     * {@link RoomControl#GAME_START_FAILED}（RoomControl が全員に送る）。
     */
    public static final String START_FAILED = "START_FAILED";
    /** 仮：要求の処理中にサーバで問題が起きたことを、送ってきた接続に知らせる（CM → クライアント）。data は message（画面に出す文） */
    public static final String ERROR = "ERROR";

    /** ERROR で送る文。例外の内容は入れない */
    private static final String SERVER_ERROR_MESSAGE = "サーバで問題が発生しました。もう一度お試しください。";

    /** 仮：JOIN_ROOM の data の中の合言葉のキー名（班でまだ決まっていない） */
    public static final String KEY_ROOM_PASSWORD = "roomPassword";

    /** App への REST 要求のタイムアウト */
    private static final Duration REST_TIMEOUT = Duration.ofSeconds(5);

    /** App のゲームの受け口（GameApiController）のパス */
    private static final String GAME_API_PATH = "/api/games";

    /** ゲーム中のルームで開始を押したが、App のゲームの有無を確かめられなかったときに送る文 */
    static final String GAME_STATE_UNKNOWN_MESSAGE =
            "ゲームの状態を確認できませんでした。少し待ってから、もう一度お試しください。";

    /** 1つのセッションへの送信にかけてよい時間（ミリ秒）。超えたらそのセッションを閉じる */
    private static final int SEND_TIME_LIMIT_MILLIS = 10_000;

    /** 1つのセッションに送りきれずにためておける量（バイト）。超えたらそのセッションを閉じる */
    private static final int SEND_BUFFER_SIZE_LIMIT = 512 * 1024;

    /** 接続中の全員に ping を送る間隔（秒） */
    static final long PING_INTERVAL_SECONDS = 10;

    /** 最後の応答からこの秒数がたった接続を、切断として扱う。ping の応答を2回続けて逃しても、まだ切断にはならない長さ */
    static final long RESPONSE_TIMEOUT_SECONDS = 40;

    /** 応答がなくなった接続を探す間隔（秒）。ping と同じ間隔だと、切断として扱うのが最大で 10 秒ほど遅れるため短くする */
    static final long TIMEOUT_CHECK_INTERVAL_SECONDS = 1;

    /** ping の送信と、応答がなくなった接続の確認を行うスレッドの名前 */
    static final String KEEP_ALIVE_THREAD_NAME = "cm-keep-alive";

    /** ログで伏せた値の代わりに出す文字列 */
    private static final String MASKED_VALUE = "***";

    /**
     * ログ用に伏せ字にするとき、たどる JSON の入れ子の深さの上限。
     * これより深いものは本文を出さない（極端に深い入れ子でスタックがあふれないように）。
     */
    private static final int MASK_MAX_DEPTH = 64;

    // ---- 設計図の属性 ----
    /** App の REST の基準 URL（例：http://localhost:8081/app） */
    private final String app_server_url;

    private final HttpClient http_client;

    // ---- 実装のために追加した属性 ----

    /** セッションIDから LoginUser を探すため（UC004〜006 の findBySessionId）。AccountControl と同じものを渡す */
    private final LoginUserList login_user_list;

    /** セッションID → 接続（接続中のものだけ。切断と決まったら外す） */
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    /** 応答の確認を行うスレッド（1本）。始めていなければ null */
    private ScheduledExecutorService keep_alive_executor;
    private final ExecutorService keep_alive_workers = Executors.newThreadPerTaskExecutor(
            Thread.ofPlatform().daemon().name("cm-keep-alive-worker-", 0).factory());

    /** アカウント・戦績の保存先（設計図の connection の代わり。MySQL かメモリ） */
    private final Database database;

    private AccountControl accountControl;
    private RoomControl roomControl;
    private DisconnectControl disconnectControl;
    private ResultControl resultControl;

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
     * 1つの接続の状態。受信処理と切断処理は、どちらも lock を持って行う（同時に行わないため）。
     * <p>
     * 切断処理をしたい側は、closed を true にしてから、待たずに lock を試す（{@link #handleDisconnectIfPossible}）。
     * 取れなければ、lock を持っている側が、放したあとに closed を見て切断処理をする（{@link #releaseAndHandleDisconnect}）。
     * 待つと、ルームのロックを持ったスレッドと互いに待ち合って、止まることがあるため。
     */
    private static final class Connection {
        final String session_id;
        /** 複数のスレッドから同時に送っても安全なように包んだセッション */
        final WebSocketSession session;
        final ReentrantLock lock = new ReentrantLock();
        final AtomicBoolean ping_pending = new AtomicBoolean();
        final AtomicBoolean timeout_pending = new AtomicBoolean();
        /** 最後に応答があった時刻（{@link #now()} の値） */
        volatile long last_response_nanos;
        /** 切断と決まったら true。以後のメッセージは処理しない */
        volatile boolean closed;
        /** 切断処理を始めたら true（1回だけ行うため）。lock を持って読み書きする */
        boolean disconnect_handled;

        Connection(WebSocketSession session, long now_nanos) {
            this.session_id = session.getId();
            this.session = session;
            this.last_response_nanos = now_nanos;
        }
    }

    /**
     * @param app_server_url  App の REST の基準 URL（例：http://localhost:8081/app）。App へ要求を送らないなら null でもよい
     * @param login_user_list ログイン中のユーザの一覧（AccountControl と同じインスタンスを渡す）
     * @throws IllegalArgumentException login_user_list が null のとき
     */
    public ClientManagementCommunication(String app_server_url, LoginUserList login_user_list) {
        this(app_server_url, login_user_list, new MemoryDatabase());
    }

    /**
     * @param database アカウント・戦績の保存先（MySqlDatabase か MemoryDatabase）
     * @throws IllegalArgumentException login_user_list・database が null のとき
     */
    public ClientManagementCommunication(String app_server_url, LoginUserList login_user_list, Database database) {
        if (login_user_list == null) {
            throw new IllegalArgumentException("login_user_list は null にできません");
        }
        if (database == null) {
            throw new IllegalArgumentException("database は null にできません");
        }
        this.app_server_url = app_server_url;
        this.login_user_list = login_user_list;
        this.database = database;
        this.http_client = HttpClient.newBuilder()
                // 既定の HTTP/2 だと App 側のサーバによっては相性が出るので 1.1 に固定する
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(REST_TIMEOUT)
                .build();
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
        connections.put(session.getId(), new Connection(
                new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MILLIS, SEND_BUFFER_SIZE_LIMIT), now()));
        LOG.info("接続：{}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        receiveMessage(session.getId(), message.getPayload());
    }

    /** ping への応答（pong）を受けた */
    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) {
        Connection connection = connections.get(session.getId());
        if (connection != null) {
            connection.lock.lock();
            try {
                if (!connection.closed) {
                    connection.last_response_nanos = now();
                }
            } finally {
                releaseAndHandleDisconnect(connection);
            }
        }
    }

    /**
     * クライアントからのメッセージを受け取る（設計図の receiveMessage）。
     * 接続していない・切断と決まった接続のものは処理しない（ログインし直された状態で残らないように）。
     * 処理中に切断と決まったら、処理が終わってから切断処理をする。
     *
     * @param session_id 送ってきた接続のセッションID
     * @param message    受信した文字列
     */
    public void receiveMessage(String session_id, String message) {
        LOG.info("受信（{}）：{}", session_id, maskForLog(message));
        Connection connection = session_id == null ? null : connections.get(session_id);
        if (connection == null) {
            LOG.warn("接続していないため無視しました（{}）", session_id);
            return;
        }
        connection.lock.lock();
        try {
            if (connection.closed) {
                LOG.warn("切断した接続からのため無視しました（{}）", session_id);
                return;
            }
            connection.last_response_nanos = now();
            dispatchMessage(session_id, message);
        } finally {
            // 処理中は pong を読めないことがあるので、処理にかかった時間を「応答がない時間」に数えない
            connection.last_response_nanos = now();
            releaseAndHandleDisconnect(connection);
        }
    }

    /**
     * メッセージを type ごとに振り分ける。
     * 形式が正しくないメッセージは、返信の形式が決まっていないため、ログに残して無視する。
     * 処理中に例外が起きたら、送ってきた接続に ERROR を送る。接続は切らずに続ける
     * （Spring は例外が外に出ると接続を閉じるため、ここで止める）。
     *
     * @param session_id 送ってきた接続のセッションID
     * @param message    受信した文字列
     */
    private void dispatchMessage(String session_id, String message) {
        JsonObject envelope = parseEnvelope(message);
        if (envelope == null) {
            LOG.warn("形式が正しくないため無視しました（{}）", session_id);
            return;
        }
        String type = envelope.get("type").getAsString();
        JsonObject data = envelope.has("data") && envelope.get("data").isJsonObject()
                ? envelope.getAsJsonObject("data") : new JsonObject();

        // UC004〜006：セッションIDからログインユーザを特定する
        LoginUser login_user = login_user_list.findBySessionId(session_id);

        try {
            switch (type) {
                case SIGN_UP -> onSignUp(session_id, data);
                case LOGIN -> onLogin(session_id, data);
                case CREATE_ROOM, JOIN_ROOM, LEAVE_ROOM, START_GAME -> {
                    if (login_user == null) {
                        LOG.warn("ログインしていないセッションからの {} を無視しました（{}）", type, session_id);
                        return;
                    }
                    switch (type) {
                        case CREATE_ROOM -> onCreateRoom(login_user, data);
                        case JOIN_ROOM -> onJoinRoom(login_user, data);
                        case LEAVE_ROOM -> onLeaveRoom(login_user, data);
                        default -> onStartGame(login_user);
                    }
                }
                case LOGOUT -> onLogout(login_user);
                case GET_RESULTS -> onGetResults(login_user);
                default -> LOG.warn("対応していない type です：{}（{}）", type, session_id);
            }
        } catch (RuntimeException e) {
            LOG.error("処理中に例外（type={}、{}）", type, session_id, e);
            sendServerError(session_id);
        }
    }

    /** ERROR を送る。送信に失敗しても例外を外に出さない（外に出ると、Spring が接続を閉じるため） */
    private void sendServerError(String session_id) {
        try {
            sendMessageToSession(session_id, createMessage(ERROR, Map.of("message", SERVER_ERROR_MESSAGE)));
        } catch (RuntimeException e) {
            LOG.warn("ERROR を送れませんでした（{}）：{}", session_id, e.toString());
        }
    }

    /**
     * UC004：ルームを作成し、作成した本人に ROOM_UPDATED を送る（UC004 の 4.1）。
     * すでにルームに入っていて作成できなければ、JOIN_FAILED を送る。
     */
    protected void onCreateRoom(LoginUser login_user, JsonObject data) {
        if (roomControl == null) {
            LOG.warn("RoomControl が未設定です");
            return;
        }
        Room room = roomControl.createRoom(login_user);
        if (room == null) {
            sendMessage(login_user, createMessage(JOIN_FAILED,
                    Map.of("result", "ALREADY_IN_ROOM")));
            return;
        }
        Map<String, Object> response = Map.of(
                KEY_ROOM_PASSWORD, room.getPassword(),
                "host", room.getHost().getUserName(),
                "members", room.getMemberNames());
        sendMessage(login_user, createMessage(ROOM_UPDATED, response));
    }

    /**
     * UC005：ルームに参加する。参加できたときの ROOM_UPDATED は、RoomControl がルームの全員に送る。
     * 参加できなければ、ここで本人に JOIN_FAILED（result は結果コード）を送る（UC005 の E1）。
     */
    protected void onJoinRoom(LoginUser login_user, JsonObject data) {
        if (roomControl == null) {
            LOG.warn("RoomControl が未設定です");
            return;
        }
        String roomPassword = getJsonString(data, KEY_ROOM_PASSWORD);
        String result = roomControl.joinRoom(login_user, roomPassword);
        if (!"SUCCESS".equals(result)) {
            sendMessage(login_user, createMessage(JOIN_FAILED, Map.of("result", result)));
        }
    }

    /**
     * UC006：ルームから退出する。ホストが退出したらルームを解散する（RoomControl.leaveRoom の中で行う）。
     * 退出処理のあと、退出した本人に LEFT_ROOM を返す（UC006 の 6.1）。
     */
    protected void onLeaveRoom(LoginUser login_user, JsonObject data) {
        if (roomControl == null) {
            LOG.warn("RoomControl が未設定です");
            return;
        }
        roomControl.leaveRoom(login_user);
        sendMessage(login_user, createMessage(LEFT_ROOM, null));
    }

    protected void onSignUp(String sessionId, JsonObject data) {
        if (accountControl == null) {
            return;
        }
        String userName = getJsonString(data, "userName");
        String password = getJsonString(data, "password");
        String result = accountControl.signUp(userName, password);
        if ("success".equals(result)) {
            sendMessageToSession(sessionId, createMessage(SIGN_UP_SUCCESS, Map.of("result", "success")));
        } else {
            sendMessageToSession(sessionId, createMessage(SIGN_UP_FAILED, Map.of("message", result)));
        }
    }

    protected void onLogin(String sessionId, JsonObject data) {
        if (accountControl == null) {
            return;
        }
        String userName = getJsonString(data, "userName");
        String password = getJsonString(data, "password");
        String result = accountControl.login(userName, password, sessionId);
        if ("success".equals(result)) {
            sendMessageToSession(sessionId, createMessage(LOGIN_SUCCESS,
                    Map.of("result", "success", "userName", userName)));
        } else {
            sendMessageToSession(sessionId, createMessage(LOGIN_FAILED,
                    Map.of("message", result)));
        }
    }

    /**
     * UC003：ログアウトする。切断のとき（DisconnectControl.handleDisconnect）と同じ順番で、
     * ルームから退出させて（ホストならルームを解散する）から、ログイン状態を外す。
     * 本人に送るのは LOGOUT_SUCCESS だけで、LEFT_ROOM は送らない（画面はスタート画面に戻るため）。
     */
    protected void onLogout(LoginUser loginUser) {
        if (loginUser == null) {
            return;
        }
        if (roomControl != null) {
            roomControl.leaveRoom(loginUser);
        }
        if (accountControl != null) {
            accountControl.logout(loginUser);
        }
        sendMessageToSession(loginUser.getSessionId(),
                createMessage(LOGOUT_SUCCESS, Map.of("result", "success")));
    }

    /**
     * UC007：ゲームを開始する。人数不足とホスト以外で開始できなければ、本人だけに {@link #START_FAILED} を送る（開始不可通知）。
     * <p>
     * 次のときは、ここでは何も送らない。
     * <ul>
     *   <li>開始できたとき（SUCCESS）と、App で始められなかったとき（{@link RoomControl#START_FAILED}）：
     *       RoomControl が GAME_STARTED・GAME_START_FAILED を送る。ここでも送ると二重になる。</li>
     *   <li>ホスト以外が押したが、ルームがゲーム中のとき（NOT_HOST）：始まっているゲームの画面にエラーが出ないように、送らない。</li>
     * </ul>
     * ホストが押したがルームがゲーム中のとき（IN_GAME）は、App にそのゲームがあるかを確かめる
     * （App が落ちたり、ゲームの終了の知らせが届かなかったりすると、ルームがゲーム中のまま残るため）。
     * <ul>
     *   <li>ゲームがある：ホストが開始ボタンを2回押したときの2回目なので、何も送らない
     *       （送ると、始まっているゲームの画面にエラーが出てしまう）。</li>
     *   <li>ゲームが無い、または、だれも参加しないまま放置されている（stale）：ルームを待機中に戻し、開始をもう一度だけ試す。
     *       その結果は、ふつうに開始したときと同じに扱う。放置されたゲームは、App が作り直しの要求のときに片づける。
     *       もう一度ゲーム中になっていたら（ほかの要求が先に開始したなど）、確かめ直さずに終わる。</li>
     *   <li>分からない（App の応答が無い、接続できない、エラーを返した など）：ルームはそのままにし、本人だけに {@link #START_FAILED}
     *       （result は IN_GAME）を送る。</li>
     * </ul>
     * App への確認はルームのロックを持たずに行う。確かめている間に、本人がルームから外れたり、ルームが解散されたり、
     * ルームがゲーム中でなくなったりしていたら、何もしない。
     */
    protected void onStartGame(LoginUser loginUser) {
        if (roomControl == null) {
            return;
        }
        handleStartResult(loginUser, roomControl.startGame(loginUser), true);
    }

    /**
     * RoomControl.startGame の結果に応じて、本人に知らせる。
     *
     * @param check_app IN_GAME のときに App のゲームの有無を確かめるか（開始し直したあとは確かめない）
     */
    private void handleStartResult(LoginUser loginUser, String result, boolean check_app) {
        switch (result) {
            case RoomControl.NOT_ENOUGH_MEMBERS ->
                    sendStartFailed(loginUser, result, "4人そろっていないため、ゲームを開始できません。");
            case RoomControl.NOT_HOST -> {
                Room room = loginUser.getCurrentRoom();
                if (room != null && room.isInGame()) {
                    LOG.info("ゲーム中のため、開始の要求を無視しました（{}）：{}", loginUser.getUserName(), result);
                } else {
                    sendStartFailed(loginUser, result, "ゲームを開始できるのはホストだけです。");
                }
            }
            case RoomControl.IN_GAME -> {
                if (check_app) {
                    restartIfGameMissing(loginUser);
                } else {
                    LOG.info("ゲーム中のため、開始の要求を無視しました（{}）：{}", loginUser.getUserName(), result);
                }
            }
            default -> { } // SUCCESS・START_FAILED：RoomControl が送信済み
        }
    }

    /**
     * ゲーム中のルームのホストが開始を押したとき、App にそのゲームがあるかを確かめ、無ければ待機中に戻して開始し直す。
     * 動きは {@link #onStartGame} の説明のとおり。
     */
    private void restartIfGameMissing(LoginUser host) {
        Room room = host.getCurrentRoom();
        if (room == null) {
            return;
        }
        // ルームのロックを持たずに確かめる（待っている間も、ほかの人が退出などをできるように）
        AppGameStatus status = checkGameOnApp(room.getPassword());
        if (status == AppGameStatus.STALE) {
            LOG.warn("App のゲームは、だれも参加しないまま放置されているため、作り直します（{}）", host.getUserName());
        } else if (status == AppGameStatus.EXISTS) {
            LOG.info("ゲーム中のため、開始の要求を無視しました（{}）", host.getUserName());
            return;
        }
        if (status == AppGameStatus.UNKNOWN) {
            if (host.getCurrentRoom() == room) {
                sendStartFailed(host, RoomControl.IN_GAME, GAME_STATE_UNKNOWN_MESSAGE);
            }
            return;
        }
        synchronized (room) {
            if (host.getCurrentRoom() != room || !room.isHost(host) || !room.isInGame()
                    || roomControl.getRoomList() == null
                    || roomControl.getRoomList().findByPassword(room.getPassword()) != room) {
                LOG.info("確かめている間にルームが変わったため、開始し直しませんでした（{}）", host.getUserName());
                return;
            }
            LOG.warn("App にゲームが無いため、ゲーム中のまま残っていたルームを待機中に戻して、開始し直します（{}）",
                    host.getUserName());
            roomControl.returnToWaiting(room);
        }
        handleStartResult(host, roomControl.startGame(host), false);
    }

    /** App にゲームがあるかを確かめた結果 */
    private enum AppGameStatus {
        /** ゲームがある（App が 200 を返した） */
        EXISTS,
        /** ゲームは無い（App が 404 を返した） */
        ABSENT,
        /** ゲームはあるが、だれも参加しないまま放置されている（App が 200 で stale=true を返した）。App は作り直しの要求で片づける */
        STALE,
        /** 分からない（時間内に応答が無い、接続できない、ほかの状態コード、URL が未設定・正しくない、中断された） */
        UNKNOWN
    }

    /**
     * App に、そのルームのゲームがあるかを GET で確かめる（App 側の受け口は GameApiController の
     * GET /api/games/{roomCode}。ゲームがあれば 200、無ければ 404）。
     * URL の組み立て・時間の上限・ログは {@link #sendRequest} に合わせている。
     *
     * @param room_code 合言葉
     */
    private AppGameStatus checkGameOnApp(String room_code) {
        // 合言葉は数字だけだが、URL の区切りの文字が入っても別のパスにならないようにエンコードする
        String endpoint = GAME_API_PATH + "/"
                + URLEncoder.encode(room_code, StandardCharsets.UTF_8).replace("+", "%20");
        if (app_server_url == null) {
            LOG.warn("App の URL が設定されていないため、ゲームの有無を確かめられません（{}）", endpoint);
            return AppGameStatus.UNKNOWN;
        }
        URI uri;
        HttpRequest request;
        try {
            uri = URI.create(joinUrl(app_server_url, endpoint));
            request = HttpRequest.newBuilder(uri)
                    .timeout(REST_TIMEOUT)
                    .GET()
                    .build();
        } catch (IllegalArgumentException e) {
            LOG.warn("App の URL が正しくありません：{} + {}", app_server_url, endpoint);
            return AppGameStatus.UNKNOWN;
        }
        LOG.info("App へ確認：GET {}", uri);
        try {
            HttpResponse<String> response = http_client.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            LOG.info("App から応答：{} {}", status, maskForLog(response.body()));
            return switch (status) {
                case 200 -> isStaleGame(response.body()) ? AppGameStatus.STALE : AppGameStatus.EXISTS;
                case 404 -> AppGameStatus.ABSENT;
                default -> AppGameStatus.UNKNOWN;
            };
        } catch (HttpConnectTimeoutException e) {
            // 接続の時間切れは、App が動いているかどうか分からない（ConnectException より先に受ける）
            LOG.warn("App への接続が時間内に終わりませんでした（{}）：{}", uri, e.toString());
            return AppGameStatus.UNKNOWN;
        } catch (ConnectException e) {
            // 接続できなかった：App が止まっているのか、一時的な通信の失敗なのか分からない。
            // 動いているゲームを巻き戻さないように、「無い」とは決めない（App が戻れば、404 でやり直せる）
            LOG.warn("App に接続できませんでした（{}）：{}", uri, e.toString());
            return AppGameStatus.UNKNOWN;
        } catch (IOException e) {
            LOG.warn("App のゲームの有無を確かめられませんでした（{}）：{}", uri, e.toString());
            return AppGameStatus.UNKNOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("App への確認が中断されました（{}）", uri);
            return AppGameStatus.UNKNOWN;
        }
    }

    /** App の GET の本文が stale=true なら true。読めない・項目が無い（古い App）ときは false（ゲームがあるものとして扱う） */
    private static boolean isStaleGame(String body) {
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) {
                return false;
            }
            JsonElement stale = parsed.getAsJsonObject().get("stale");
            return stale instanceof JsonPrimitive primitive && primitive.isBoolean() && primitive.getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void sendStartFailed(LoginUser login_user, String result, String message) {
        sendMessage(login_user, createMessage(START_FAILED, Map.of("result", result, "message", message)));
    }

    protected void onGetResults(LoginUser loginUser) {
        if (loginUser == null || resultControl == null) {
            return;
        }
        List<ResultData> results;
        try {
            results = resultControl.getResults(loginUser.getUserName());
        } catch (DatabaseException e) {
            // UC008 Ex-1：戦績の取得に失敗
            LOG.warn("戦績を取得できませんでした（{}）：{}", loginUser.getUserName(), e.toString());
            sendMessage(loginUser, createMessage(GET_RESULTS_RESULT,
                    Map.of("error", "戦績を読み込めませんでした")));
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ResultData result : results) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("roomCode", result.getRoomCode());
            row.put("gameCount", result.getGameCount());
            row.put("finishedAt", result.getFinishedAt());
            row.put("rank", result.getRank());
            row.put("order", result.getOrder());
            row.put("role", result.getRole());
            rows.add(row);
        }
        LoginUser recipient = loginUser;
        sendMessage(recipient, createMessage(GET_RESULTS_RESULT, Map.of("results", rows)));
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        // 接続が切れた場合は、このあと Spring が afterConnectionClosed を呼ぶので、ここでは記録だけする
        LOG.warn("通信エラー（{}）：{}", session.getId(), exception.toString());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Connection connection = connections.get(session.getId());
        // null なら、すでに切断として扱っている（2回目は処理しない）
        if (connection == null) {
            return;
        }
        LOG.info("切断：{}（{}）", session.getId(), status);
        markClosed(connection);
        handleDisconnectIfPossible(connection);
    }

    /** 切断と決める。これ以後、この接続のメッセージは処理せず、この接続への送信もしない */
    private void markClosed(Connection connection) {
        connection.closed = true;
        connections.remove(connection.session_id, connection);
    }

    /**
     * 切断処理をする。ほかの処理が lock を持っていれば、待たずに戻る（その処理が、終わったあとに切断処理をする）。
     * 自分のスレッドが持っているとき（この接続のメッセージの処理中に、この接続が閉じたとき）も同じ。
     */
    private void handleDisconnectIfPossible(Connection connection) {
        if (connection.lock.isHeldByCurrentThread() || !connection.lock.tryLock()) {
            return;
        }
        try {
            if (connection.disconnect_handled) {
                return;
            }
            connection.disconnect_handled = true;
            onDisconnect(connection.session_id);
        } catch (RuntimeException e) {
            LOG.error("切断処理中に例外（{}）", connection.session_id, e);
        } finally {
            connection.lock.unlock();
        }
    }

    /** lock を放し、持っている間に切断と決まっていたら切断処理をする。受信処理と時間切れの確認は、必ずこれで lock を放す */
    private void releaseAndHandleDisconnect(Connection connection) {
        connection.lock.unlock();
        // 放したあとに見る。放す前に見ると、見てから放すまでの間に切断と決まったとき、だれも切断処理をしない
        if (connection.closed) {
            handleDisconnectIfPossible(connection);
        }
    }

    /**
     * 切断されたとき（正常に閉じた場合も、想定外に切れた場合も、応答がなくなった場合も）に、1つの接続につき1回だけ呼ばれる。
     * 同じ接続のメッセージの処理中には呼ばれない（終わってから呼ばれる）。
     * ルームからの退出（ホストならルームの解散）とログアウトは、DisconnectControl が行う。
     */
    protected void onDisconnect(String session_id) {
        if (disconnectControl != null) {
            disconnectControl.handleDisconnect(session_id);
        }
    }

    // ------------------------------------------------------------------
    // 応答の確認（通知なしに切れた接続を見つける）
    // ------------------------------------------------------------------

    /** 応答の確認を始める（Bean になったときに Spring が呼ぶ） */
    @Override
    public synchronized void afterPropertiesSet() {
        if (keep_alive_executor != null) {
            return;
        }
        keep_alive_executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, KEEP_ALIVE_THREAD_NAME);
            thread.setDaemon(true);
            return thread;
        });
        keep_alive_executor.scheduleWithFixedDelay(() -> runSafely(this::sendPings),
                PING_INTERVAL_SECONDS, PING_INTERVAL_SECONDS, TimeUnit.SECONDS);
        keep_alive_executor.scheduleWithFixedDelay(() -> runSafely(() -> closeTimedOutConnections(now())),
                TIMEOUT_CHECK_INTERVAL_SECONDS, TIMEOUT_CHECK_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /** 応答の確認を止める（サーバの終了時に Spring が呼ぶ） */
    @Override
    public synchronized void destroy() {
        if (keep_alive_executor != null) {
            keep_alive_executor.shutdownNow();
            keep_alive_executor = null;
        }
        keep_alive_workers.shutdownNow();
    }

    /** 例外を外に出さない（外に出ると、ScheduledExecutorService が次から実行しなくなるため） */
    private static void runSafely(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            LOG.error("応答の確認中に例外", e);
        }
    }

    /** 今の時刻（ナノ秒）。PC の時計を変えても影響されないもの。差だけに意味がある。テストで時刻を進められるように分けてある */
    long now() {
        return System.nanoTime();
    }

    /** 接続中の全員に ping を送る。1つの接続で失敗しても、ほかの接続には送る */
    void sendPings() {
        for (Connection connection : connections.values()) {
            submitKeepAlive(connection.ping_pending, () -> sendPing(connection));
        }
    }

    private void sendPing(Connection connection) {
        if (connection.closed) {
            return;
        }
        try {
            connection.session.sendMessage(new PingMessage());
        } catch (SessionLimitExceededException e) {
            // 上限を超えると、包んだセッションはそれ以降の送信を黙って捨てるようになるので、切断として扱う
            LOG.warn("送信が詰まったため切断として扱います（{}）：{}", connection.session_id, e.getMessage());
            markClosed(connection);
            handleDisconnectIfPossible(connection);
            closeQuietly(connection.session, e.getStatus());
        } catch (IOException | RuntimeException e) {
            // ここでは切断にしない。応答がないままなら、時間切れで切断として扱う
            LOG.warn("ping を送れませんでした（{}）：{}", connection.session_id, e.toString());
        }
    }

    /**
     * 最後の応答から {@value #RESPONSE_TIMEOUT_SECONDS} 秒以上たった接続を、切断として扱う。
     * 接続ごとに切断処理（ルームからの退出とログアウト）をして、そのあとで接続を閉じる。
     *
     * @param now_nanos 今の時刻（{@link #now()} の値）
     */
    void closeTimedOutConnections(long now_nanos) {
        for (Connection connection : connections.values()) {
            if (isTimedOut(connection, now_nanos)) {
                submitKeepAlive(connection.timeout_pending, () -> {
                    if (disconnectIfTimedOut(connection, now_nanos)) {
                        closeQuietly(connection.session, CloseStatus.SESSION_NOT_RELIABLE);
                    }
                });
            }
        }
    }

    private void submitKeepAlive(AtomicBoolean pending, Runnable task) {
        if (!pending.compareAndSet(false, true)) {
            return;
        }
        try {
            executeKeepAliveTask(() -> {
                try {
                    runSafely(task);
                } finally {
                    pending.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            pending.set(false);
        }
    }

    void executeKeepAliveTask(Runnable task) {
        keep_alive_workers.execute(task);
    }

    /** @return 時間切れで切断として扱ったら true。メッセージを処理中の接続は、時間切れにしない */
    private boolean disconnectIfTimedOut(Connection connection, long now_nanos) {
        if (!isTimedOut(connection, now_nanos) || !connection.lock.tryLock()) {
            return false;
        }
        try {
            // lock を取るまでの間に、メッセージの処理が終わって時刻が新しくなったかもしれないので、もう一度見る
            if (connection.closed || !isTimedOut(connection, now_nanos)) {
                return false;
            }
            LOG.warn("応答がないため切断として扱います（{}）：最後の応答から {} 秒", connection.session_id,
                    TimeUnit.NANOSECONDS.toSeconds(now_nanos - connection.last_response_nanos));
            markClosed(connection);
            return true;
        } finally {
            releaseAndHandleDisconnect(connection);
        }
    }

    private static boolean isTimedOut(Connection connection, long now_nanos) {
        return now_nanos - connection.last_response_nanos >= TimeUnit.SECONDS.toNanos(RESPONSE_TIMEOUT_SECONDS);
    }

    /** @return その接続の最後の応答の時刻（{@link #now()} の値）。接続中でなければ null。テストで確かめるため */
    Long getLastResponseNanos(String session_id) {
        Connection connection = connections.get(session_id);
        return connection == null ? null : connection.last_response_nanos;
    }

    // ------------------------------------------------------------------
    // 送信
    // ------------------------------------------------------------------

    public void setAccountControl(AccountControl accountControl) {
        this.accountControl = accountControl;
    }

    public void setRoomControl(RoomControl roomControl) {
        this.roomControl = roomControl;
    }

    public void setDisconnectControl(DisconnectControl disconnectControl) {
        this.disconnectControl = disconnectControl;
    }

    public void setResultControl(ResultControl resultControl) {
        this.resultControl = resultControl;
    }

    private static String getJsonString(JsonObject data, String key) {
        if (data == null || !data.has(key) || data.get(key).isJsonNull()) {
            return null;
        }
        JsonElement value = data.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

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
     * セッションIDを指定して送信する（ログイン前の接続にも送れる）。
     * 戻り値などは {@link #sendMessage(LoginUser, String)} と同じ。
     */
    public boolean sendMessageToSession(String session_id, String msg) {
        if (msg == null) {
            throw new IllegalArgumentException("msg は null にできません");
        }
        WebSocketSession session = findSession(session_id);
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
        WebSocketSession session = findSession(session_id);
        return session != null && session.isOpen();
    }

    /** @return 接続中のセッションの数 */
    public int getConnectionCount() {
        return connections.size();
    }

    /** @return 接続中のセッション（包んだもの）。なければ null */
    private WebSocketSession findSession(String session_id) {
        Connection connection = session_id == null ? null : connections.get(session_id);
        return connection == null ? null : connection.session;
    }

    // ---- database（保存先は Database。cm.storage で MySQL かメモリかを選ぶ） ----
    // DB に接続できないなどのときは DatabaseException になる

    /** @return そのユーザ名のアカウント。なければ null */
    public UserData findAccount(String userName) {
        return database.findAccount(userName);
    }

    /** @return 保存できたら true。同じユーザ名がすでにあれば false */
    public boolean saveAccount(String userName, String password) {
        return database.saveAccount(userName, password);
    }

    /** @return そのユーザの戦績。なければ空のリスト */
    public List<ResultData> findMatchResults(String userName) {
        return database.findMatchResults(userName);
    }

    /**
     * 1回のゲームの戦績（参加者全員分）をまとめて保存する。
     * MySQL では1回のゲームを games の1行にまとめるので、1件ずつではなくまとめて渡す。
     *
     * @return 保存できたら true
     */
    public boolean saveMatchResults(List<ResultData> results) {
        return database.saveMatchResults(results);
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
     * 大文字小文字を問わず password で終わるキーとゲーム接続トークンを伏せる。
     * ただし合言葉のキー {@link #KEY_ROOM_PASSWORD}（roomPassword）は伏せない。
     * <p>
     * 仮。キー名が班で決まったら直す。
     */
    static boolean isSecretKey(String key) {
        return !KEY_ROOM_PASSWORD.equals(key)
                && (key.toLowerCase(Locale.ROOT).endsWith("password") || "gametoken".equalsIgnoreCase(key));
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
