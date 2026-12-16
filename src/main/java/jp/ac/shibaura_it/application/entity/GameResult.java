package jp.ac.shibaura_it.application.entity;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1ゲーム分の結果（クラス図 GameResult）。
 *
 * results : ユーザ名 → 身分（上がった順に並ぶ）
 * roles   : ユーザ名 → 役職（A〜D。クライアント管理サーバが DB の game_results.role に保存する）
 */
public class GameResult {

    private static final Gson GSON = new Gson();

    private final String room_code;
    /** 何戦目の結果か */
    private final int game_count;
    private final Map<String, Rank> results = new LinkedHashMap<>();
    private final Map<String, String> roles = new LinkedHashMap<>();
    private Date finished_at;

    public GameResult(String room_code, int game_count) {
        this.room_code = room_code;
        this.game_count = game_count;
    }

    /** プレイヤーの身分と役職を記録する */
    public void addResult(Player player, Rank rank) {
        results.put(player.getUserName(), rank);
        if (player.getRole() != null) {
            roles.put(player.getUserName(), player.getRole());
        }
    }

    /**
     * ユーザの役職を返す。
     *
     * @param user_id ユーザ名
     * @return 役職（記録がなければ null）
     */
    public String getRole(String user_id) {
        return roles.get(user_id);
    }

    /**
     * ユーザの身分を返す。
     *
     * @param user_id ユーザ名
     * @return 身分（記録がなければ null）
     */
    public Rank getResult(String user_id) {
        return results.get(user_id);
    }

    /**
     * 保存・送信用の JSON 文字列にする。
     * 例: {"roomCode":"123456","gameCount":1,"finishedAt":"2026-12-16 15:00:00",
     *      "results":[{"userName":"taro","rank":"DAIHUGO","order":1,"role":"A"}, ...]}
     * 役職が決まっていないプレイヤーの行には role を入れない。
     */
    public String toRecord() {
        JsonObject json = new JsonObject();
        json.addProperty("roomCode", room_code);
        json.addProperty("gameCount", game_count);
        Date date = (finished_at != null) ? finished_at : new Date();
        json.addProperty("finishedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(date));
        JsonArray array = new JsonArray();
        for (Map.Entry<String, Rank> e : results.entrySet()) {
            JsonObject row = new JsonObject();
            row.addProperty("userName", e.getKey());
            row.addProperty("rank", e.getValue().name());
            row.addProperty("order", e.getValue().ordinal() + 1);
            String role = roles.get(e.getKey());
            if (role != null) {
                row.addProperty("role", role);
            }
            array.add(row);
        }
        json.add("results", array);
        return GSON.toJson(json);
    }

    public String getRoomCode() {
        return room_code;
    }

    public int getGameCount() {
        return game_count;
    }

    public Map<String, Rank> getResults() {
        return Collections.unmodifiableMap(results);
    }

    public Date getFinishedAt() {
        return finished_at;
    }

    public void setFinishedAt(Date finished_at) {
        this.finished_at = finished_at;
    }
}
