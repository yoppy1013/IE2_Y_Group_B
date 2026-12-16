package jp.ac.shibaura_it.application.control;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

/**
 * 手番・カード選択の持ち時間を計る（クラス図 TimeControl）。
 *
 * startTimer() で残り時間を time_limit 秒に戻して数え始め、0 になると onTimeout() を呼ぶ。
 * 時間切れの処理はタイマー用のスレッドで動くため、受け取る側（GameControl）は synchronized にしておくこと。
 *
 * タイマーを止めた直後に時間切れが重なると、古い時間切れが届くことがある。
 * そのため開始・リセットのたびに「世代番号」を進め、時間切れの通知に世代番号を付けて渡す。
 * 受け取る側は isCurrent(世代番号) で古い通知を無視できる。
 *
 * time_limit が 0 以下ならタイマーは動かない（単体テスト用）。
 */
public class TimeControl {

    private final int time_limit;
    private volatile int remaining_time;

    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> task;
    private long generation;
    private LongConsumer timeout_handler = gen -> { };

    /**
     * @param time_limit 持ち時間（秒）
     */
    public TimeControl(int time_limit) {
        this.time_limit = time_limit;
        this.remaining_time = time_limit;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "game-timer");
            t.setDaemon(true);
            return t;
        });
    }

    /** 時間切れのときに呼ぶ処理を設定する（引数は世代番号） */
    public void setTimeoutHandler(LongConsumer handler) {
        this.timeout_handler = handler;
    }

    /** 残り時間を time_limit に戻して数え始める */
    public synchronized void startTimer() {
        cancelTask();
        generation++;
        remaining_time = time_limit;
        if (time_limit <= 0) {
            return;
        }
        final long gen = generation;
        task = scheduler.scheduleAtFixedRate(() -> tick(gen), 1, 1, TimeUnit.SECONDS);
    }

    /** タイマーを止め、残り時間を time_limit に戻す */
    public synchronized void resetTimer() {
        cancelTask();
        generation++;
        remaining_time = time_limit;
    }

    /** 時間切れの処理を呼ぶ（タイマーから呼ばれる。テストで時間切れを起こすときにも使える） */
    public void onTimeout() {
        long gen;
        synchronized (this) {
            cancelTask();
            remaining_time = 0;
            gen = generation;
        }
        timeout_handler.accept(gen);
    }

    /** 渡された世代番号が今のタイマーのものか */
    public synchronized boolean isCurrent(long gen) {
        return gen == generation;
    }

    /** タイマー用のスレッドを止める（ゲーム終了時に呼ぶ） */
    public synchronized void shutdown() {
        cancelTask();
        scheduler.shutdownNow();
    }

    private void tick(long gen) {
        boolean timeout;
        synchronized (this) {
            if (gen != generation) {
                return;
            }
            remaining_time--;
            timeout = remaining_time <= 0;
        }
        if (timeout) {
            onTimeout();
        }
    }

    private void cancelTask() {
        if (task != null) {
            task.cancel(false);
            task = null;
        }
    }

    public int getTimeLimit() {
        return time_limit;
    }

    public int getRemainingTime() {
        return remaining_time;
    }
}
