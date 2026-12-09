package jp.ac.shibaura_it.application.communication;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.websocket.CloseReason;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;
import jp.ac.shibaura_it.application.control.GameControl;
import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * クライアントとの WebSocket 通信（クラス図 AppCommunication）。
 *
 * 接続先: ws://(アプリケーションサーバのアドレス):8081/app/game
 * 1つの接続ごとに1つのインスタンスが作られる（クライアント1人 = 1インスタンス）。
 *
 * 受信するメッセージ（JSON、"type" で種類を見分ける）:
 *   {"type":"JOIN","roomCode":"123456","userName":"taro","sessionId":"..."}  … 最初に必ず送る
 *   {"type":"PLAY","cards":["S3","H3"]}                 … カードを出す（UC101）
 *   {"type":"PASS"}                                     … パス（UC102）
 *   {"type":"SELECT","cards":["D5"]}                    … 7渡し・10捨て・カード交換で選んだカード（UC103）
 *   {"type":"ABILITY","target":"hanako","cards":["S9"]} … 能力を使う（UC106。target・cards は役職により省略）
 *   {"type":"CONTINUE","continue":true}                 … ホストが続行（true）／終了（false）を選ぶ（UC108）
 *
 * 送信するメッセージの種類は GameControl のコメントを参照。
 */
@ServerEndpoint("/game")
public class AppCommunication {

    private static final Logger LOG = LoggerFactory.getLogger(AppCommunication.class);

    private String user_name;
    private Session session;
    private volatile boolean is_connected;

    /** 参加しているゲーム（JOIN が成功するまで null） */
    private GameControl game_control;
    /** サーバ側から切断したか（このときは切断扱いにしない） */
    private volatile boolean closed_by_server;
    /** セッションがないとき（単体テスト）に送信内容をためておく */
    private final List<String> sent_messages = Collections.synchronizedList(new ArrayList<>());

    /** WebSocket のコンテナが使う。単体テストでもこのまま作れる */
    public AppCommunication() {
    }

    @OnOpen
    public void onOpen(Session session) {
        this.session = session;
        this.is_connected = true;
    }

    /**
     * メッセージを受信したときの処理。種類ごとに GameControl の処理を呼ぶ。
     *
     * @param msg 受信した JSON 文字列
     */
    @OnMessage
    public void receiveMessage(String msg) {
        JsonObject json;
        String type;
        try {
            json = JsonParser.parseString(msg).getAsJsonObject();
            type = json.get("type").getAsString();
        } catch (RuntimeException e) {
            sendError("メッセージの形式が正しくありません");
            return;
        }

        if ("JOIN".equals(type)) {
            handleJoin(json);
            return;
        }
        if (game_control == null) {
            sendError("先に JOIN を送ってください");
            return;
        }
        Player player = game_control.findPlayer(user_name);
        if (player == null) {
            sendError("ゲームの参加者ではありません");
            return;
        }
        try {
            switch (type) {
                case "PLAY" -> game_control.handlePlay(player, parseCards(json));
                case "PASS" -> game_control.handlePass(player);
                case "SELECT" -> game_control.handleSelect(player, parseCards(json));
                case "ABILITY" -> game_control.handleAbilityAction(player, json.toString());
                case "CONTINUE" -> game_control.handleContinue(player,
                        json.has("continue") && json.get("continue").getAsBoolean());
                default -> sendError("不明なメッセージです: " + type);
            }
        } catch (IllegalArgumentException e) {
            sendError(e.getMessage());
        }
    }

    private void handleJoin(JsonObject json) {
        if (game_control != null) {
            sendError("すでに参加しています");
            return;
        }
        String room_code = getString(json, "roomCode");
        String name = getString(json, "userName");
        String session_id = getString(json, "sessionId");
        GameControl gc = GameRegistry.find(room_code).orElse(null);
        if (gc == null || name == null) {
            // クライアント管理サーバから知らされていない接続は受け付けない
            sendError("参加できるゲームがありません");
            close();
            return;
        }
        this.user_name = name;
        String error = gc.join(name, session_id, this);
        if (error != null) {
            this.user_name = null;
            sendError(error);
            close();
            return;
        }
        this.game_control = gc;
    }

    @OnClose
    public void onClose(Session session, CloseReason reason) {
        is_connected = false;
        if (!closed_by_server && game_control != null) {
            Player player = game_control.findPlayer(user_name);
            if (player != null) {
                game_control.onDisconnect(player);
            }
        }
    }

    @OnError
    public void onError(Session session, Throwable error) {
        LOG.warn("通信エラー（{}）: {}", user_name, error.toString());
    }

    /**
     * このクライアントにメッセージを送る。
     *
     * @param msg JSON 文字列
     */
    public void sendMessage(String msg) {
        if (session == null) {
            sent_messages.add(msg); // 単体テスト用
            return;
        }
        if (!session.isOpen()) {
            return;
        }
        // 同じセッションへの同時送信は例外になるため、送信は1つずつ行う
        synchronized (this) {
            try {
                session.getBasicRemote().sendText(msg);
            } catch (IOException | IllegalStateException e) {
                LOG.warn("{} への送信に失敗しました: {}", user_name, e.toString());
            }
        }
    }

    /** 同じゲームの参加者全員（自分を含む）にメッセージを送る */
    public void broadcast(String msg) {
        if (game_control == null) {
            sendMessage(msg);
            return;
        }
        for (AppCommunication c : game_control.getConnections()) {
            c.sendMessage(msg);
        }
    }

    /** サーバ側から接続を閉じる（切断扱いにはしない） */
    public void close() {
        closed_by_server = true;
        is_connected = false;
        if (session != null && session.isOpen()) {
            try {
                session.close();
            } catch (IOException e) {
                LOG.warn("切断に失敗しました: {}", e.toString());
            }
        }
    }

    /** エラーを送る: {"type":"ERROR","message":"..."} */
    public void sendError(String message) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "ERROR");
        json.addProperty("message", message);
        sendMessage(json.toString());
    }

    /** "cards":["S3","JK"] をカードのリストにする（形式が違えば IllegalArgumentException） */
    private static List<Card> parseCards(JsonObject json) {
        List<Card> cards = new ArrayList<>();
        if (!json.has("cards") || !json.get("cards").isJsonArray()) {
            return cards;
        }
        JsonArray array = json.getAsJsonArray("cards");
        for (JsonElement e : array) {
            cards.add(Card.fromCode(e.getAsString()));
        }
        return cards;
    }

    private static String getString(JsonObject json, String key) {
        JsonElement e = json.get(key);
        return (e == null || e.isJsonNull()) ? null : e.getAsString();
    }

    public String getUserName() {
        return user_name;
    }

    public boolean isConnected() {
        return session == null || is_connected;
    }

    /** 単体テスト用：送信した内容（セッションがないときだけ記録される） */
    public List<String> getSentMessages() {
        return sent_messages;
    }
}
