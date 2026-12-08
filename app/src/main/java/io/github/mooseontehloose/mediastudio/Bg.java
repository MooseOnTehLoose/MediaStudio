package io.github.mooseontehloose.mediastudio;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs network work off the main thread and hands the result back to a live activity. */
public final class Bg {
    public interface Ok<T> {
        void done(T value);
    }

    public interface Err {
        void failed(Exception e);
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Bg() {
    }

    public static <T> void run(Activity a, Callable<T> work, Ok<T> ok, Err err) {
        POOL.execute(() -> {
            T v = null;
            Exception ex = null;
            try {
                v = work.call();
            } catch (Exception e) {
                ex = e;
            }
            final T value = v;
            final Exception error = ex;
            MAIN.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (error == null) {
                    if (ok != null) ok.done(value);
                } else if (err != null) {
                    err.failed(error);
                } else if (a instanceof Base) {
                    ((Base) a).showError(error);
                }
            });
        });
    }

    public static <T> void run(Activity a, Callable<T> work, Ok<T> ok) {
        run(a, work, ok, null);
    }

    public static Handler main() {
        return MAIN;
    }
}
