package com.offpay.chaos;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

/** Releases all threads at once and reports the results. */
record Storm(int threads, List<Outcome> outcomes, long elapsedMs) {

    static Storm fire(int threads, IntFunction<Outcome> task) throws Exception {
        var ready = new CountDownLatch(threads);
        var go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.apply(index);
                }));
            }
            if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("threads not ready");
            long start = System.nanoTime();
            go.countDown();
            List<Outcome> results = new ArrayList<>();
            for (var f : futures) results.add(f.get(60, TimeUnit.SECONDS));
            return new Storm(threads, results, (System.nanoTime() - start) / 1_000_000);
        } finally {
            pool.shutdownNow();
        }
    }

    long count(Outcome o) {
        return outcomes.stream().filter(o::equals).count();
    }

    void report(String name, long settled, BigDecimal ledgerSum) {
        System.out.printf("""

                | Scenario | Threads | Requests | Settled | Rejected/Dup | Errors | Elapsed ms | Ledger sum |
                |---|---|---|---|---|---|---|---|
                | %s | %d | %d | %d | %d | %d | %d | %s |
                %n""", name, threads, outcomes.size(), settled,
                outcomes.size() - settled - count(Outcome.ERROR), count(Outcome.ERROR),
                elapsedMs, ledgerSum.toPlainString());
    }
}
