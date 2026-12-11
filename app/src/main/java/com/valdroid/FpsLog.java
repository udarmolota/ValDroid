package com.valdroid;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.function.LongSupplier;

/**
 * Frame rate in the log, for comparing runs from bug reports ("smoother on emulation" vs native):
 * every 30 s of play one line with the average, the lowest and the highest one-second rate and how
 * many seconds fell under 20 FPS. Reads the same presented-frame counter as the performance bar
 * (box64: nativeGetFrameCount, native engine: the bridge's), once a second, whether the bar is shown
 * or not. The counter only counts frames, so a single long frame shows as a low second, not by itself.
 * Runs on the main thread: one JNI read per second.
 */
public final class FpsLog {
    private static final String TAG = "ValDroid/Fps";
    private static final long SAMPLE_MS = 1000;
    private static final int WINDOW_SECONDS = 30;
    private static final int LOW_FPS = 20;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LongSupplier counter;   // presented frames so far, < 0 when not available yet
    private long lastCount = -1, lastTime;
    private int seconds, lowSeconds, minFps = Integer.MAX_VALUE, maxFps;
    private long windowFrames, windowMs;

    public FpsLog(LongSupplier counter) {
        this.counter = counter;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            sample();
            ui.postDelayed(this, SAMPLE_MS);
        }
    };

    /** (Re)start, e.g. when the game comes to the front. The first second only primes the counter. */
    public void start() {
        ui.removeCallbacks(tick);
        lastCount = -1;
        ui.postDelayed(tick, SAMPLE_MS);
    }

    /** Stop, e.g. in the background; a part-filled window is written out first. */
    public void stop() {
        ui.removeCallbacks(tick);
        if (seconds >= 5) flush();
        else resetWindow();
        lastCount = -1;
    }

    private void sample() {
        long count;
        try { count = counter.getAsLong(); }
        catch (Throwable t) { return; }
        long now = SystemClock.elapsedRealtime();
        if (count < 0) return;
        if (lastCount < 0 || count < lastCount) {   // first sample, or the counter restarted
            lastCount = count;
            lastTime = now;
            return;
        }
        long dFrames = count - lastCount, dMs = now - lastTime;
        lastCount = count;
        lastTime = now;
        if (dMs <= 0) return;
        int fps = (int) Math.round(dFrames * 1000.0 / dMs);
        if (dFrames == 0 && seconds == 0) return;   // nothing drawn yet (loading screen before the game)
        seconds++;
        windowFrames += dFrames;
        windowMs += dMs;
        if (fps < minFps) minFps = fps;
        if (fps > maxFps) maxFps = fps;
        if (fps < LOW_FPS) lowSeconds++;
        if (seconds >= WINDOW_SECONDS) flush();
    }

    private void flush() {
        if (seconds > 0 && windowMs > 0) {
            double avg = windowFrames * 1000.0 / windowMs;
            Log.i(TAG, String.format(java.util.Locale.ROOT,
                    "%ds: avg %.1f, min %d, max %d, seconds under %d: %d",
                    seconds, avg, minFps, maxFps, LOW_FPS, lowSeconds));
        }
        resetWindow();
    }

    private void resetWindow() {
        seconds = lowSeconds = maxFps = 0;
        minFps = Integer.MAX_VALUE;
        windowFrames = windowMs = 0;
    }
}
