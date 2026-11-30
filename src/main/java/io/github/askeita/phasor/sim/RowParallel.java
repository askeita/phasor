package io.github.askeita.phasor.sim;

import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;

/**
 * Splits a range of grid rows over a shared {@link ForkJoinPool}. FDTD half-steps read one field and write another,
 * so row chunks are independent and results are bit-identical to the serial loop.
 */
final class RowParallel {

    /** Grids smaller than this are not worth the synchronisation cost of a parallel step. */
    static final int MIN_CELLS = 150_000;

    @FunctionalInterface
    interface RowTask {
        void run(int rowFrom, int rowTo);
    }

    private static final int DEFAULT_THREADS = defaultThreads();
    private static volatile ForkJoinPool pool;

    private RowParallel() {
    }

    /** PHASOR_THREADS if set (1 disables parallelism), otherwise min(available processors, 8). */
    static int defaultThreads() {
        String env = System.getenv("PHASOR_THREADS");
        if (env != null && !env.isBlank()) {
            try {
                return Math.max(1, Integer.parseInt(env.trim()));
            } catch (NumberFormatException ignored) {
                // fall through to the automatic choice
            }
        }
        return Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));
    }

    static int defaultThreadCount() {
        return DEFAULT_THREADS;
    }

    private static ForkJoinPool pool() {
        ForkJoinPool p = pool;
        if (p == null) {
            synchronized (RowParallel.class) {
                if (pool == null) {
                    pool = new ForkJoinPool(Math.max(2, DEFAULT_THREADS));
                }
                p = pool;
            }
        }
        return p;
    }

    /** Runs {@code task} over rows [0, rows) using {@code threads} chunks; the caller runs the last chunk. */
    static void run(int threads, int rows, RowTask task) {
        int chunks = Math.min(threads, rows);
        if (chunks <= 1) {
            task.run(0, rows);
            return;
        }
        ForkJoinTask<?>[] forked = new ForkJoinTask<?>[chunks - 1];
        ForkJoinPool p = pool();
        for (int c = 0; c < chunks - 1; c++) {
            int from = (int) ((long) rows * c / chunks);
            int to = (int) ((long) rows * (c + 1) / chunks);
            forked[c] = p.submit(() -> task.run(from, to));
        }
        task.run((int) ((long) rows * (chunks - 1) / chunks), rows);
        for (ForkJoinTask<?> t : forked) {
            t.join();
        }
    }
}
