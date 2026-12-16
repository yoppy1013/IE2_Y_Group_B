package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.databaseserver.ResultData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ResultControlTest {

    private final ResultControl resultControl = new ResultControl(null);

    private static ResultData result(int order) {
        return new ResultData("123456", 1, "2026-12-16 12:00:00", "taro", "DAIHUGO", order);
    }

    @Test
    @DisplayName("calculateWinRate_1番に上がった回数÷ゲーム数")
    void winRate() {
        assertEquals(0.5, resultControl.calculateWinRate(List.of(result(1), result(2), result(1), result(4))));
        assertEquals(1.0, resultControl.calculateWinRate(List.of(result(1))));
        assertEquals(0.0, resultControl.calculateWinRate(List.of(result(3))));
    }

    @Test
    @DisplayName("calculateWinRate_戦績がなければ 0.0")
    void winRate_empty() {
        assertEquals(0.0, resultControl.calculateWinRate(List.of()));
        assertEquals(0.0, resultControl.calculateWinRate(null));
    }
}
