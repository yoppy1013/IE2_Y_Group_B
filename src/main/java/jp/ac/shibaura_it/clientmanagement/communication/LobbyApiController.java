package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.clientmanagement.control.ResultControl;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.databaseserver.DatabaseException;
import jp.ac.shibaura_it.clientmanagement.databaseserver.ResultData;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@Profile("clientmanagement")
public class LobbyApiController {

    private final ResultControl resultControl;
    private final RoomControl roomControl;
    private final RoomList roomList;

    public LobbyApiController(ResultControl resultControl, RoomControl roomControl, RoomList roomList) {
        this.resultControl = resultControl;
        this.roomControl = roomControl;
        this.roomList = roomList;
    }

    @PostMapping("/api/results")
    public ResponseEntity<?> saveResults(@RequestBody String body) {
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            String roomCode = json.get("roomCode").getAsString();
            int gameCount = json.get("gameCount").getAsInt();
            String finishedAt = json.get("finishedAt").getAsString();
            JsonArray rows = json.getAsJsonArray("results");
            List<ResultData> results = new ArrayList<>();
            for (JsonElement element : rows) {
                JsonObject row = element.getAsJsonObject();
                results.add(new ResultData(
                        roomCode,
                        gameCount,
                        finishedAt,
                        row.get("userName").getAsString(),
                        row.get("rank").getAsString(),
                        row.get("order").getAsInt(),
                        // 役職（MySQL の game_results.role は必須）。App が送ってこなければ null
                        row.has("role") && !row.get("role").isJsonNull() ? row.get("role").getAsString() : null));
            }
            boolean saved;
            try {
                saved = resultControl.saveResults(results);
            } catch (DatabaseException e) {
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .body("{\"error\":\"データベースに保存できません\"}");
            }
            if (!saved) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("{\"error\":\"戦績を保存できません\"}");
            }
            return ResponseEntity.ok().body("{\"saved\":true}");
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("{\"error\":\"戦績の形式が正しくありません\"}");
        }
    }

    @PostMapping("/api/rooms/{roomCode}/finish")
    public ResponseEntity<?> finishRoom(@PathVariable String roomCode,
                                        @RequestBody(required = false) String body) {
        Room room = roomList.findByPassword(roomCode);
        if (room != null) {
            synchronized (room) {
                roomControl.returnToWaiting(room);
            }
        }
        return ResponseEntity.ok().build();
    }
}
