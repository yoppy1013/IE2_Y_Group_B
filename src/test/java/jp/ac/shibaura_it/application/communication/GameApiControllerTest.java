package jp.ac.shibaura_it.application.communication;

import jp.ac.shibaura_it.application.control.GameControl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameApiControllerTest {

    private static final String ROOM_CODE = "123456";
    private static final Map<String, String> TOKENS = Map.of(
            "taro", "game-token-taro",
            "hanako", "game-token-hanako",
            "jiro", "game-token-jiro",
            "saburo", "game-token-saburo");

    @AfterEach
    void tearDown() {
        GameRegistry.clear();
    }

    @Test
    void cancelGame_requiresHostTokenAndRemovesRegisteredGame() {
        GameControl game = new GameControl(ROOM_CODE, "taro",
                List.of("taro", "hanako", "jiro", "saburo"), TOKENS, null, new Random(1), 0);
        assertTrue(GameRegistry.register(ROOM_CODE, game));
        GameApiController controller = new GameApiController();

        assertEquals(HttpStatus.FORBIDDEN,
                controller.cancelGame(ROOM_CODE, "{\"userName\":\"hanako\",\"gameToken\":\"game-token-hanako\"}")
                        .getStatusCode());
        assertTrue(GameRegistry.find(ROOM_CODE).isPresent());

        assertEquals(HttpStatus.FORBIDDEN,
                controller.cancelGame(ROOM_CODE, "{\"userName\":\"taro\",\"gameToken\":\"wrong\"}")
                        .getStatusCode());
        assertTrue(GameRegistry.find(ROOM_CODE).isPresent());

        assertEquals(HttpStatus.NO_CONTENT,
                controller.cancelGame(ROOM_CODE, "{\"userName\":\"taro\",\"gameToken\":\"game-token-taro\"}")
                        .getStatusCode());
        assertFalse(GameRegistry.find(ROOM_CODE).isPresent());
    }

    @Test
    void cancelGame_doesNotCancelAfterPlayersHaveJoined() {
        GameControl game = new GameControl(ROOM_CODE, "taro",
                List.of("taro", "hanako", "jiro", "saburo"), TOKENS, null, new Random(1), 0);
        assertTrue(GameRegistry.register(ROOM_CODE, game));
        for (String userName : List.of("taro", "hanako", "jiro", "saburo")) {
            assertNull(game.join(userName, TOKENS.get(userName), new AppCommunication()));
        }

        assertEquals(HttpStatus.FORBIDDEN,
                new GameApiController().cancelGame(ROOM_CODE,
                                "{\"userName\":\"taro\",\"gameToken\":\"game-token-taro\"}")
                        .getStatusCode());
        assertTrue(GameRegistry.find(ROOM_CODE).isPresent());
        game.getTimeControl().shutdown();
    }

    private static final List<String> NAMES = List.of("taro", "hanako", "jiro", "saburo");

    private static String createBody() {
        StringBuilder members = new StringBuilder();
        for (String name : NAMES) {
            if (members.length() > 0) {
                members.append(',');
            }
            // トークンは 43 文字の英数字・_・-
            String token = (name + "_".repeat(43)).substring(0, 43);
            members.append("{\"userName\":\"").append(name).append("\",\"gameToken\":\"").append(token).append("\"}");
        }
        return "{\"roomCode\":\"" + ROOM_CODE + "\",\"host\":\"taro\",\"members\":[" + members + "]}";
    }

    /** 作ってから長い時間がたった（だれも接続していない）ゲーム。実際に60秒待たなくて済むように、作成時刻を書き換える */
    private static GameControl staleGame() {
        GameControl game = new GameControl(ROOM_CODE, "taro", NAMES, TOKENS, null, new Random(1), 0);
        try {
            java.lang.reflect.Field created = GameControl.class.getDeclaredField("created_nanos");
            created.setAccessible(true);
            created.setLong(game, System.nanoTime()
                    - java.util.concurrent.TimeUnit.SECONDS.toNanos(GameControl.STALE_AFTER_SECONDS + 1));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        assertTrue(game.isStale());
        return game;
    }

    @Test
    void createGame_replacesStaleGameWithSameRoomCode() {
        GameControl stale = staleGame();
        assertTrue(GameRegistry.register(ROOM_CODE, stale));

        var response = new GameApiController().createGame(createBody(), new MockHttpServletRequest());

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        GameControl current = GameRegistry.find(ROOM_CODE).orElseThrow();
        assertFalse(current == stale);
        current.getTimeControl().shutdown();
    }

    @Test
    void createGame_conflictsWithGameThatIsNotStale() {
        GameControl active = new GameControl(ROOM_CODE, "taro", NAMES, TOKENS, null, new Random(1), 0);
        assertTrue(GameRegistry.register(ROOM_CODE, active));

        var response = new GameApiController().createGame(createBody(), new MockHttpServletRequest());

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertTrue(GameRegistry.find(ROOM_CODE).orElseThrow() == active);
        active.getTimeControl().shutdown();
    }

    @Test
    void getGame_reportsWhetherTheGameIsStale() {
        GameControl fresh = new GameControl(ROOM_CODE, "taro", NAMES, TOKENS, null, new Random(1), 0);
        assertTrue(GameRegistry.register(ROOM_CODE, fresh));
        assertTrue(new GameApiController().getGame(ROOM_CODE).getBody().contains("\"stale\":false"));
        GameRegistry.clear();
        fresh.getTimeControl().shutdown();

        GameControl stale = staleGame();
        assertTrue(GameRegistry.register(ROOM_CODE, stale));
        assertTrue(new GameApiController().getGame(ROOM_CODE).getBody().contains("\"stale\":true"));
        stale.getTimeControl().shutdown();
    }
}
