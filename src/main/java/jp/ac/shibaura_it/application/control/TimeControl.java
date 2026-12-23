package jp.ac.shibaura_it.application.control;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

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
    private boolean expired;
    /** 今のタイマーが切れる時刻（clock の値。タイマーが動いているときだけ使う） */
    private long deadline_nanos;
    /** 今の時刻（ナノ秒）。テストでは差し替える */
    private final LongSupplier clock;

    /**
     * @param time_limit 持ち時間（秒）
     */
    public TimeControl(int time_limit) {
        this(time_limit, System::nanoTime);
    }

    TimeControl(int time_limit, LongSupplier clock) {
        this.clock = clock;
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
        expired = false;
        if (time_limit <= 0) {
            return;
        }
        final long gen = generation;
        deadline_nanos = clock.getAsLong() + TimeUnit.SECONDS.toNanos(time_limit);
        long delay = Math.max(0, deadline_nanos - clock.getAsLong());
        task = scheduler.schedule(() -> expire(gen), delay, TimeUnit.NANOSECONDS);
    }

    /** タイマーを止め、残り時間を time_limit に戻す */
    public synchronized void resetTimer() {
        cancelTask();
        generation++;
        remaining_time = time_limit;
        expired = false;
    }

    /** 今のタイマーを時間切れにする（テストで時間切れを起こすときに使う） */
    public void onTimeout() {
        long gen;
        synchronized (this) {
            gen = generation;
        }
        expire(gen);
    }

    /**
     * 世代番号 gen のタイマーを時間切れにする。
     * gen が今のタイマーでなければ（判定のあとで、手番が進んで startTimer() が呼ばれていたら）何もしない。
     * 判定に使った gen をそのまま渡すことで、新しく始まった次の人のタイマーを止めたり、
     * 次の人を時間切れ扱いにしたりしないようにする。
     */
    void expire(long gen) {
        synchronized (this) {
            if (gen != generation) {
                return;
            }
            cancelTask();
            remaining_time = 0;
            expired = true;
        }
        timeout_handler.accept(gen);
    }

    /** 今のタイマーの世代番号（テスト用） */
    synchronized long currentGeneration() {
        return generation;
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
        synchronized (this) {
            if (task == null) {
                return remaining_time;
            }
            long remaining_nanos = deadline_nanos - clock.getAsLong();
            return remaining_nanos <= 0 ? 0
                    : (int) ((remaining_nanos + TimeUnit.SECONDS.toNanos(1) - 1)
                    / TimeUnit.SECONDS.toNanos(1));
        }
    }

    /**
     * 残り時間（ミリ秒）。タイマーが動いているときは、時間切れになる時刻までの実際の残りを返す。
     */
    public synchronized long getRemainingMillis() {
        if (task == null) {
            return remaining_time * 1000L;
        }
        long remaining_nanos = deadline_nanos - clock.getAsLong();
        return remaining_nanos <= 0 ? 0
                : (remaining_nanos + 999_999L) / 1_000_000L;
    }

    /** タイマーが動作中で、締切に達しているか */
    public synchronized boolean isExpired() {
        return expired || (task != null && deadline_nanos - clock.getAsLong() <= 0);
    }
}
