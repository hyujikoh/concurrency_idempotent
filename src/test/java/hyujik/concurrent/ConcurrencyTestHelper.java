package hyujik.concurrent;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */

/**
 * 동시성 테스트를 위한 헬퍼 클래스입니다.
 * 여러 스레드에서 동시에 작업을 실행하고 동기화하는 기능을 제공합니다.
 */
public class ConcurrencyTestHelper {

    /**
     * 지정된 작업을 여러 스레드에서 동시에 실행합니다.
     *
     * @param threadCount 동시에 실행할 스레드의 수
     * @param task        각 스레드에서 실행할 작업(Runnable)
     * @throws InterruptedException 스레드가 인터럽트될 경우 발생
     */
    public static void executeConcurrently(int threadCount, Runnable task)
            throws InterruptedException {

        // 각각의 CountDownLatch는 스레드 동기화를 위해 사용됩니다
        CountDownLatch readyLatch = new CountDownLatch(threadCount); // 모든 스레드의 준비 상태를 추적
        CountDownLatch startLatch = new CountDownLatch(1);          // 모든 스레드의 동시 시작을 제어
        CountDownLatch doneLatch = new CountDownLatch(threadCount); // 모든 스레드의 작업 완료를 추적

        // 고정 크기의 스레드 풀을 생성하여 작업을 관리
        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {

            // 지정된 수만큼 스레드를 생성하고 작업을 제출
            for (int i = 0; i < threadCount; i++) {
                executor.submit(() -> {
                    try {
                        readyLatch.countDown(); // 이 스레드의 준비 상태를 알림
                        startLatch.await();     // 다른 모든 스레드가 준비될 때까지 대기
                        task.run();             // 모든 스레드가 동시에 작업 실행
                    } catch (InterruptedException e) {
                        // 인터럽트 발생 시 현재 스레드의 인터럽트 상태를 재설정
                        Thread.currentThread().interrupt();
                    } finally {
                        doneLatch.countDown();  // 이 스레드의 작업 완료를 알림
                    }
                });
            }

            // 모든 스레드가 준비될 때까지 메인 스레드가 대기
            readyLatch.await();
            // 모든 스레드에게 동시 시작 신호를 보냄
            startLatch.countDown();
            // 모든 스레드의 작업이 완료될 때까지 메인 스레드가 대기
            doneLatch.await();

            // 스레드 풀을 정상적으로 종료
            executor.shutdown();
        }
    }
}

