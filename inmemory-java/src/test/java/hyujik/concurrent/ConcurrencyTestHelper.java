package hyujik.concurrent;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */

/**
 * 동시성 테스트를 위한 헬퍼 클래스입니다.
 * 여러 스레드를 같은 출발선에 세운 뒤 한 번에 출발시키고, 모두 끝날 때까지 기다립니다.
 *
 * <ul>
 *     <li>작업 안에서 던져진 예외는 모아 두었다가 테스트 스레드에서 다시 던집니다. (예외가 조용히 사라지지 않게)</li>
 *     <li>정해진 시간 안에 끝나지 않으면 실패시킵니다. (교착 상태에서 테스트가 멈추지 않게)</li>
 * </ul>
 */
public final class ConcurrencyTestHelper {

    private static final long TIMEOUT_SECONDS = 30;

    private ConcurrencyTestHelper() {
    }

    /** 체크 예외를 던질 수 있는 작업 */
    @FunctionalInterface
    public interface Task {
        void run() throws Exception;
    }

    /** 스레드 번호(0부터 threadCount - 1)를 받는 작업. 번호로 키를 고르는 등 요청을 고르게 나눌 때 씁니다. */
    @FunctionalInterface
    public interface IndexedTask {
        void run(int index) throws Exception;
    }

    /**
     * 지정된 작업을 여러 스레드에서 동시에 실행합니다.
     *
     * @param threadCount 동시에 실행할 스레드의 수
     * @param task        각 스레드에서 실행할 작업
     */
    public static void executeConcurrently(int threadCount, Task task) throws InterruptedException {
        executeConcurrently(threadCount, index -> task.run());
    }

    /**
     * 지정된 작업을 여러 스레드에서 동시에 실행합니다. 작업은 자기 스레드 번호를 받습니다.
     *
     * @param threadCount 동시에 실행할 스레드의 수
     * @param task        각 스레드에서 실행할 작업
     */
    public static void executeConcurrently(int threadCount, IndexedTask task) throws InterruptedException {

        // 각각의 CountDownLatch는 스레드 동기화를 위해 사용됩니다
        CountDownLatch readyLatch = new CountDownLatch(threadCount); // 모든 스레드의 준비 상태를 추적
        CountDownLatch startLatch = new CountDownLatch(1);          // 모든 스레드의 동시 시작을 제어
        CountDownLatch doneLatch = new CountDownLatch(threadCount); // 모든 스레드의 작업 완료를 추적
        Queue<Throwable> errors = new ConcurrentLinkedQueue<>();     // 작업 중 발생한 예외

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        try {
            for (int i = 0; i < threadCount; i++) {
                int index = i;
                executor.execute(() -> {
                    try {
                        readyLatch.countDown(); // 이 스레드의 준비 상태를 알림
                        startLatch.await();     // 다른 모든 스레드가 준비될 때까지 대기
                        task.run(index);        // 모든 스레드가 동시에 작업 실행
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        errors.add(e);
                    } catch (Throwable t) {
                        errors.add(t);          // 예외를 삼키지 않고 기록
                    } finally {
                        doneLatch.countDown();  // 이 스레드의 작업 완료를 알림
                    }
                });
            }

            // 모든 스레드가 준비될 때까지 메인 스레드가 대기
            awaitOrFail(readyLatch, "모든 스레드가 준비되지 못했습니다.");
            // 모든 스레드에게 동시 시작 신호를 보냄
            startLatch.countDown();
            // 모든 스레드의 작업이 완료될 때까지 대기 (무한정 기다리지 않음)
            awaitOrFail(doneLatch, "끝나지 않은 작업이 있습니다. 교착 상태를 의심하세요.");
        } finally {
            executor.shutdownNow();
        }

        if (!errors.isEmpty()) {
            AssertionError error = new AssertionError(
                    "작업 " + threadCount + "개 중 " + errors.size() + "개가 예외를 던졌습니다.", errors.peek());
            errors.stream().skip(1).limit(5).forEach(error::addSuppressed);
            throw error;
        }
    }

    private static void awaitOrFail(CountDownLatch latch, String message) throws InterruptedException {
        if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError(TIMEOUT_SECONDS + "초 안에 끝나지 않았습니다: " + message);
        }
    }
}
