package jp.ac.shibaura_it.application.control;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TimeControlTest {

    /** 実際のタイマーが途中で切れないよう、持ち時間は長くしておく */
    private final TimeControl time_control = new TimeControl(1000);
    private final List<Long> timeouts = new ArrayList<>();

    TimeControlTest() {
        time_control.setTimeoutHandler(timeouts::add);
    }

    @AfterEach
    void tearDown() {
        time_control.shutdown();
    }

    @Test
    @DisplayName("expire_判定のあとに次の手番が始まっていたら、次の人を時間切れにしない")
    void staleExpireIsIgnored() {
        time_control.startTimer();
        long judged = time_control.currentGeneration();   // タイマーが「時間切れ」と判定した世代

        time_control.startTimer();                        // その直後にカードが出され、次の人の手番が始まった
        long next = time_control.currentGeneration();

        time_control.expire(judged);                      // 判定した世代で時間切れ処理が届く

        assertTrue(timeouts.isEmpty(), "次の人が時間切れ扱いになった");
        assertFalse(time_control.isExpired());
        assertTrue(time_control.isCurrent(next));
        assertEquals(1000, time_control.getRemainingTime(), "次の人の持ち時間が消えた");
    }

    @Test
    @DisplayName("expire_今のタイマーなら時間切れの処理を呼ぶ")
    void currentExpireFires() {
        time_control.startTimer();
        long gen = time_control.currentGeneration();

        time_control.expire(gen);

        assertEquals(List.of(gen), timeouts);
        assertEquals(0, time_control.getRemainingTime());
        assertTrue(time_control.isExpired());
    }

    @Test
    @DisplayName("getRemainingMillis_手番の途中でも実際の残りを返す（1秒単位に切り上げない）")
    void remainingMillisIsExact() {
        long[] now = {0};
        TimeControl tc = new TimeControl(30, () -> now[0]);
        try {
            tc.startTimer();
            now[0] = 10_700_000_000L;   // 10.7 秒経った

            assertEquals(19_300, tc.getRemainingMillis());
            assertEquals(20, tc.getRemainingTime());

            now[0] = 31_000_000_000L;   // 持ち時間を過ぎた
            assertEquals(0, tc.getRemainingMillis());
            assertTrue(tc.isExpired());
        } finally {
            tc.shutdown();
        }
    }

    @Test
    @DisplayName("isExpired_締切までは操作を許可し、締切に達したら拒否する")
    void expiryMatchesDeadline() {
        long[] now = {0};
        TimeControl tc = new TimeControl(1, () -> now[0]);
        try {
            tc.startTimer();
            assertFalse(tc.isExpired());
            now[0] = 999_999_999L;
            assertFalse(tc.isExpired());
            assertEquals(1, tc.getRemainingMillis());
            now[0] = 1_000_000_000L;
            assertTrue(tc.isExpired());
            assertEquals(0, tc.getRemainingMillis());
        } finally {
            tc.shutdown();
        }
    }

    @Test
    @DisplayName("getRemainingMillis_止まっているときは持ち時間、時間切れのあとは 0")
    void remainingMillisWhenStopped() {
        assertEquals(1_000_000, time_control.getRemainingMillis());
        time_control.startTimer();
        time_control.resetTimer();
        assertEquals(1_000_000, time_control.getRemainingMillis());
        time_control.startTimer();
        time_control.onTimeout();
        assertEquals(0, time_control.getRemainingMillis());
    }

    @Test
    @DisplayName("onTimeout_テスト用に今のタイマーを時間切れにできる")
    void onTimeoutFiresCurrent() {
        time_control.startTimer();
        long gen = time_control.currentGeneration();

        time_control.onTimeout();

        assertEquals(List.of(gen), timeouts);
    }
}
