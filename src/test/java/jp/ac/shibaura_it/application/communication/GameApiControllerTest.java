package jp.ac.shibaura_it.application.communication;

import jp.ac.shibaura_it.application.control.GameControl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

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
}
