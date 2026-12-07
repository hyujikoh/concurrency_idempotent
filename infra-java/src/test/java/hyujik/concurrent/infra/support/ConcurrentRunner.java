package hyujik.concurrent.infra.support;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 요청 N개를 같은 출발선에서 동시에 보내고, 모두 끝날 때까지 걸린 시간을 잰다.
 * (inmemory 모듈의 ConcurrencyTestHelper와 같은 방식에 시간 측정을 더했다)
 */
public final class ConcurrentRunner {

    private static final long TIMEOUT_SECONDS = 120;

    private ConcurrentRunner() {
    }

    @FunctionalInterface
    public interface IndexedTask {
        void run(int index) throws Exception;
    }

    /**
     * @return 출발 신호부터 마지막 요청이 끝날 때까지 걸린 시간(ms)
     */
    public static long run(int requestCount, IndexedTask task) throws InterruptedException {
        CountDownLatch readyLatch = new CountDownLatch(requestCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(requestCount);
        Queue<Throwable> errors = new ConcurrentLinkedQueue<>();

        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        long elapsedMillis;
        try {
            for (int i = 0; i < requestCount; i++) {
                int index = i;
                executor.execute(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();
                        task.run(index);
                    } catch (Throwable t) {
                        errors.add(t);
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            readyLatch.await();
            long start = System.nanoTime();
            startLatch.countDown();
            if (!doneLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError(TIMEOUT_SECONDS + "초 안에 끝나지 않은 요청이 있습니다.");
            }
            elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        } finally {
            executor.shutdownNow();
        }

        if (!errors.isEmpty()) {
            AssertionError error = new AssertionError(
                    "요청 " + requestCount + "개 중 " + errors.size() + "개가 예외를 던졌습니다.", errors.peek());
            errors.stream().skip(1).limit(5).forEach(error::addSuppressed);
            throw error;
        }
        return elapsedMillis;
    }
}
