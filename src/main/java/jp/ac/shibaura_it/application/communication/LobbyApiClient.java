package jp.ac.shibaura_it.application.communication;

import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * アプリケーションサーバ → クライアント管理サーバへの REST 通信（クラス図にない補助クラス）。
 *
 * 送り先：通常は application-app.properties の lobby.url（GameApiController が渡す）。
 * 引数なしのコンストラクタでは、起動オプション -Dlobby.url → 環境変数 LOBBY_URL → http://localhost:8080 の順に決める。
 *
 * 使う API（クライアント管理サーバ側で用意してもらう必要がある。仮の仕様）：
 *   POST /api/results                 … 戦績の保存（本文は GameResult.toRecord() の JSON）
 *   POST /api/rooms/{room_code}/finish … ゲーム終了・解散の通知（本文 {"reason":"END" または "DISCONNECT"}）
 */
public class LobbyApiClient {

    private static final Logger LOG = LoggerFactory.getLogger(LobbyApiClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final String base_url;
    private final HttpClient http_client;

    /** 送り先を起動オプション・環境変数・既定値から決める */
    public LobbyApiClient() {
        this(resolveBaseUrl());
    }

    /**
     * @param base_url クライアント管理サーバの URL（null にすると通信しない。単体テスト用）
     */
    public LobbyApiClient(String base_url) {
        this.base_url = (base_url != null && base_url.endsWith("/")) ? base_url.substring(0, base_url.length() - 1) : base_url;
        this.http_client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    }

    private static String resolveBaseUrl() {
        String url = System.getProperty("lobby.url");
        if (url == null || url.isBlank()) {
            url = System.getenv("LOBBY_URL");
        }
        if (url == null || url.isBlank()) {
            url = "http://localhost:8080";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /**
     * 戦績を送る（結果が返るまで最大3秒待つ）。
     *
     * @param result_json GameResult.toRecord() の文字列
     * @return 2xx が返れば true
     */
    public boolean postResult(String result_json) {
        return post("/api/results", result_json);
    }

    /**
     * ゲームの終了・解散を知らせる（返事は待たない）。
     *
     * @param room_code 合言葉
     * @param reason   "END"（通常終了）または "DISCONNECT"（切断による解散）
     */
    public void notifyGameFinished(String room_code, String reason) {
        if (base_url == null) {
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("reason", reason);
        HttpRequest request = buildRequest("/api/rooms/" + room_code + "/finish", body.toString());
        http_client.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .exceptionally(e -> {
                    LOG.warn("クライアント管理サーバへ終了を通知できませんでした: {}", e.toString());
                    return null;
                });
    }

    private boolean post(String path, String json) {
        if (base_url == null) {
            return false;
        }
        try {
            HttpResponse<String> res = http_client.send(buildRequest(path, json), HttpResponse.BodyHandlers.ofString());
            boolean ok = res.statusCode() / 100 == 2;
            if (!ok) {
                LOG.warn("{} が {} を返しました: {}", path, res.statusCode(), res.body());
            }
            return ok;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            LOG.warn("{} に送信できませんでした: {}", path, e.toString());
            return false;
        }
    }

    private HttpRequest buildRequest(String path, String json) {
        return HttpRequest.newBuilder(URI.create(base_url + path))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
    }

    public String getBaseUrl() {
        return base_url;
    }
}
