package jp.ac.shibaura_it.application.communication;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.http.HttpServletRequest;
import jp.ac.shibaura_it.application.control.GameControl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * クライアント管理サーバ → アプリケーションサーバの REST API（クラス図にない補助クラス / UC007）。
 *
 * POST http://(アドレス):8081/app/api/games
 *   本文: {"roomCode":"123456","host":"taro",
 *          "members":[{"userName":"taro","gameToken":"xxx"},{"userName":"hanako","gameToken":"yyy"}, ...4人]}
 *        （各メンバーに固有の gameToken が必要。JOIN 時に照合する）
 *   応答: 201 {"roomCode":"123456","wsUrl":"ws://(アドレス):8081/app/game"}
 *         400 入力が正しくない ／ 409 同じ合言葉のゲームが実行中（だれも参加しないまま放置されたゲームなら、片づけて作り直す）
 *   → クライアント管理サーバは wsUrl を4人に知らせ、各クライアントが接続して JOIN を送る
 *
 * GET http://(アドレス):8081/app/api/games/{room_code}
 *   応答: 200 {"roomCode":"123456","state":"PLAYING","gameCount":1,"connected":4,"stale":false} ／ 404 該当なし
 */
@RestController
@Profile("app")
@RequestMapping("/api/games")
public class GameApiController {

    private static final MediaType JSON_UTF8 = new MediaType("application", "json", java.nio.charset.StandardCharsets.UTF_8);

    /** 持ち時間（秒）。application-app.properties の app.time-limit で変えられる */
    @Value("${app.time-limit:" + GameControl.DEFAULT_TIME_LIMIT + "}")
    private int time_limit;

    /** クライアント管理サーバの URL（application-app.properties の lobby.url。起動オプションで上書き可） */
    @Value("${lobby.url:http://localhost:8083}")
    private String lobby_url;

    /** クライアントに知らせる WebSocket の URL の先頭。空ならリクエストのホスト名・ポートから作る */
    @Value("${app.ws-base-url:}")
    private String ws_base_url;

    @PostMapping
    public ResponseEntity<String> createGame(@RequestBody String body, HttpServletRequest request) {
        String room_code;
        String host;
        List<String> names = new ArrayList<>();
        Map<String, String> game_tokens = new HashMap<>();
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            room_code = json.get("roomCode").getAsString();
            host = json.get("host").getAsString();
            JsonArray members = json.getAsJsonArray("members");
            for (JsonElement e : members) {
                if (!e.isJsonObject()) {
                    return error(HttpStatus.BAD_REQUEST, "各参加者にゲーム接続トークンが必要です");
                }
                JsonObject m = e.getAsJsonObject();
                String name = m.get("userName").getAsString();
                String game_token = m.get("gameToken").getAsString();
                if (!game_token.matches("[A-Za-z0-9_-]{43}")) {
                    return error(HttpStatus.BAD_REQUEST, "各参加者にゲーム接続トークンが必要です");
                }
                names.add(name);
                game_tokens.put(name, game_token);
            }
        } catch (RuntimeException e) {
            return error(HttpStatus.BAD_REQUEST, "リクエストの形式が正しくありません");
        }
        if (names.size() != 4 || new LinkedHashSet<>(names).size() != 4) {
            return error(HttpStatus.BAD_REQUEST, "参加者は重複のない4人を指定してください");
        }
        if (game_tokens.size() != 4 || new LinkedHashSet<>(game_tokens.values()).size() != 4) {
            return error(HttpStatus.BAD_REQUEST, "各参加者に異なるゲーム接続トークンが必要です");
        }
        if (!names.contains(host)) {
            return error(HttpStatus.BAD_REQUEST, "ホストが参加者に含まれていません");
        }

        GameControl game_control = new GameControl(room_code, host, names, game_tokens,
                new LobbyApiClient(lobby_url), new Random(), time_limit);
        if (!GameRegistry.register(room_code, game_control)) {
            // だれも参加しないまま残っている放置されたゲームなら、片づけて作り直す
            GameControl existing = GameRegistry.find(room_code).orElse(null);
            boolean replaced = existing != null && existing.discardIfStale()
                    && GameRegistry.register(room_code, game_control);
            if (!replaced) {
                game_control.getTimeControl().shutdown();
                return error(HttpStatus.CONFLICT, "同じ合言葉のゲームが実行中です");
            }
        }

        JsonObject res = new JsonObject();
        res.addProperty("roomCode", room_code);
        res.addProperty("wsUrl", buildWsUrl(request));
        return ResponseEntity.status(HttpStatus.CREATED).contentType(JSON_UTF8).body(res.toString());
    }

    @GetMapping("/{roomCode}")
    public ResponseEntity<String> getGame(@PathVariable("roomCode") String room_code) {
        GameControl gc = GameRegistry.find(room_code).orElse(null);
        if (gc == null) {
            return error(HttpStatus.NOT_FOUND, "ゲームがありません");
        }
        JsonObject res = new JsonObject();
        res.addProperty("roomCode", room_code);
        res.addProperty("state", gc.getGame().getState().name());
        res.addProperty("gameCount", gc.getGame().getGameCount());
        res.addProperty("connected", gc.getConnections().size());
        // だれも参加しないまま放置されたゲームか（クライアント管理サーバが、開始し直してよいかを決めるのに使う）
        res.addProperty("stale", gc.isStale());
        return ResponseEntity.ok().contentType(JSON_UTF8).body(res.toString());
    }

    @PostMapping("/{roomCode}/cancel")
    public ResponseEntity<?> cancelGame(@PathVariable("roomCode") String room_code,
                                        @RequestBody String body) {
        GameControl game_control = GameRegistry.find(room_code).orElse(null);
        if (game_control == null) {
            return ResponseEntity.noContent().build();
        }
        try {
            JsonObject request = JsonParser.parseString(body).getAsJsonObject();
            String user_name = request.get("userName").getAsString();
            String game_token = request.get("gameToken").getAsString();
            if (!game_control.cancelStart(user_name, game_token)) {
                return error(HttpStatus.FORBIDDEN, "ゲームの取り消しが許可されていません");
            }
            return ResponseEntity.noContent().build();
        } catch (RuntimeException e) {
            return error(HttpStatus.BAD_REQUEST, "取り消し要求の形式が正しくありません");
        }
    }

    private String buildWsUrl(HttpServletRequest request) {
        if (ws_base_url != null && !ws_base_url.isBlank()) {
            String base = ws_base_url.endsWith("/") ? ws_base_url.substring(0, ws_base_url.length() - 1) : ws_base_url;
            return base + "/game";
        }
        return "ws://" + request.getServerName() + ":" + request.getServerPort() + request.getContextPath() + "/game";
    }

    private static ResponseEntity<String> error(HttpStatus status, String message) {
        JsonObject res = new JsonObject();
        res.addProperty("error", message);
        return ResponseEntity.status(status).contentType(JSON_UTF8).body(res.toString());
    }
}
