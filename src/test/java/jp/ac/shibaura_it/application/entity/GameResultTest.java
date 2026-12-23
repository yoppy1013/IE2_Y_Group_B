package jp.ac.shibaura_it.application.entity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GameResultTest {

    private static Player player(String name, String role) {
        Player p = new Player(name);
        p.setRole(role);
        return p;
    }

    @Test
    @DisplayName("toRecord_各行に役職を入れる")
    void recordHasRoles() {
        GameResult result = new GameResult("123456", 1);
        result.addResult(player("taro", "C"), Rank.DAIHUGO);
        result.addResult(player("hanako", "A"), Rank.FUGO);
        result.addResult(player("jiro", "D"), Rank.HINMIN);
        result.addResult(player("saburo", "B"), Rank.DAIHINMIN);

        JsonArray rows = JsonParser.parseString(result.toRecord()).getAsJsonObject().getAsJsonArray("results");

        assertEquals(4, rows.size());
        JsonObject first = rows.get(0).getAsJsonObject();
        assertEquals("taro", first.get("userName").getAsString());
        assertEquals("DAIHUGO", first.get("rank").getAsString());
        assertEquals(1, first.get("order").getAsInt());
        assertEquals("C", first.get("role").getAsString());
        assertEquals("B", rows.get(3).getAsJsonObject().get("role").getAsString());
        assertEquals("A", result.getRole("hanako"));
    }

    @Test
    @DisplayName("toRecord_役職が決まっていない人の行には role を入れない")
    void noRole() {
        GameResult result = new GameResult("123456", 1);
        result.addResult(player("taro", null), Rank.DAIHUGO);

        JsonObject row = JsonParser.parseString(result.toRecord()).getAsJsonObject()
                .getAsJsonArray("results").get(0).getAsJsonObject();

        assertFalse(row.has("role"));
        assertNull(result.getRole("taro"));
    }

    @Test
    void roleIsCapturedWhenResultIsAdded() {
        GameResult result = new GameResult("123456", 1);
        Player player = player("taro", "D");
        result.addResult(player, Rank.DAIHUGO);
        player.setRole("A");

        assertEquals("D", result.getRole("taro"));
        assertEquals("D", JsonParser.parseString(result.toRecord()).getAsJsonObject()
                .getAsJsonArray("results").get(0).getAsJsonObject().get("role").getAsString());
    }
}
