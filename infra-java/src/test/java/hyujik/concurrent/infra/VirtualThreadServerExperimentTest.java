package hyujik.concurrent.infra;

import hyujik.concurrent.infra.support.AppInstances;
import hyujik.concurrent.infra.support.ExperimentReport;
import hyujik.concurrent.infra.virtualthread.BulkheadQueryService;
import hyujik.concurrent.infra.virtualthread.SlowQueryService;
import static org.assertj.core.api.Assertions.assertThat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

/**
 * 시나리오 7. 가상 스레드와 커넥션 풀
 *
 * <p>요청 1,000건이 한꺼번에 들어온다. 요청마다 10ms 걸리는 쿼리를 하나 실행하고, 커넥션 풀은 10개다.
 * 요청을 처리하는 스레드를 플랫폼 스레드 200개(Tomcat 기본 최대 스레드 수)에서 가상 스레드로 바꾸면 무엇이 달라지는지 잰다.
 *
 * <p>커넥션 대기 시간(connection-timeout)은 기본 30초를 실험 규모에 맞춰 0.5초로 줄였다.
 * 요청 1,000건 × 10ms ÷ 커넥션 10개 = 약 1초 동안 줄을 서므로, 먼저 온 순서대로 커넥션을 받지 못한 요청은 0.5초를 넘긴다.
 *
 * <p>HikariCP는 기다린 순서대로 커넥션을 주지 않는다. 커넥션을 빌릴 때 (1) 이 스레드가 전에 쓴 커넥션,
 * (2) 전체 목록에서 비어 있는 커넥션을 먼저 찾고, (3) 없을 때만 대기 줄에 선다. 그래서 방금 커넥션을 반납하고
 * 다음 요청을 집어 든 스레드가, 대기 줄에 먼저 서 있던 스레드보다 먼저 커넥션을 가져갈 수 있다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class VirtualThreadServerExperimentTest {

    private static final int REQUESTS = 1_000;
    private static final int PLATFORM_THREADS = 200;
    private static final String PINNED_EVENT = "jdk.VirtualThreadPinned";

    @FunctionalInterface
    interface Request {
        void call() throws Exception;
    }

    record Outcome(int succeeded, int connectionTimeouts, int maxInFlight, int maxExecutorQueue,
                   int maxSemaphoreWaiting, int maxConnectionWaiting, long pinnedEvents, long elapsedMillis) {

        String waitingPlaces() {
            List<String> places = new ArrayList<>();
            if (maxExecutorQueue > 0) {
                places.add("스레드 풀 큐 " + maxExecutorQueue);
            }
            if (maxSemaphoreWaiting > 0) {
                places.add("세마포어 " + maxSemaphoreWaiting);
            }
            places.add("커넥션 풀 " + maxConnectionWaiting);
            return String.join(", ", places);
        }
    }

    private final ExperimentReport report = new ExperimentReport("가상 스레드와 커넥션 풀 (Java)",
            "요청 처리 방식", "요청", "성공", "커넥션 대기 타임아웃", "동시에 처리 중인 요청(최대)",
            "기다린 곳(최대 대기 수)", "고정 이벤트", "소요(ms)");

    private AppInstances servers;
    private SlowQueryService slowQueryService;
    private BulkheadQueryService bulkheadQueryService;
    private HikariPoolMXBean connectionPool;

    @BeforeAll
    void startServer() throws Exception {
        servers = AppInstances.start(1, "spring.datasource.hikari.connection-timeout=500");
        slowQueryService = servers.bean(SlowQueryService.class);
        bulkheadQueryService = servers.bean(BulkheadQueryService.class);
        connectionPool = servers.bean(DataSource.class).unwrap(HikariDataSource.class).getHikariPoolMXBean();

        // 워밍업: 커넥션 10개를 모두 만들고, 측정에 쓰는 코드 경로를 한 번씩 지나간다 (기록하지 않음)
        run(Executors.newFixedThreadPool(PLATFORM_THREADS), 100, slowQueryService::query);
        run(Executors.newVirtualThreadPerTaskExecutor(), 100, bulkheadQueryService::query);
    }

    @AfterAll
    void stopServer() {
        servers.close();
        report.writeTo("java-virtual-thread");
    }

    @Test
    @Order(1)
    @DisplayName("플랫폼 스레드 200개: 동시 실행은 200개로 묶이지만, 스레드가 커넥션보다 많아 커넥션 대기 타임아웃이 난다")
    void platformThreads() throws Exception {
        Outcome outcome = run(Executors.newFixedThreadPool(PLATFORM_THREADS), REQUESTS, slowQueryService::query);
        record("플랫폼 스레드 " + PLATFORM_THREADS + "개", outcome);

        assertThat(outcome.maxInFlight()).isLessThanOrEqualTo(PLATFORM_THREADS);
        assertThat(outcome.maxConnectionWaiting()).isLessThanOrEqualTo(PLATFORM_THREADS); // 스레드 수를 넘을 수 없다
        // 커넥션을 기다린 요청은 약 190개라 먼저 온 순서대로라면 약 0.2초면 받는다. 그래도 0.5초를 넘기는 요청이 생긴다.
        assertThat(outcome.connectionTimeouts()).isPositive();
        assertThat(outcome.succeeded() + outcome.connectionTimeouts()).isEqualTo(REQUESTS);
    }

    @Test
    @Order(2)
    @DisplayName("가상 스레드: 1,000건이 한꺼번에 커넥션 풀로 몰려, 줄 뒤쪽 요청이 커넥션 대기 시간을 넘겨 실패한다")
    void virtualThreads() throws Exception {
        Outcome outcome = run(Executors.newVirtualThreadPerTaskExecutor(), REQUESTS, slowQueryService::query);
        record("가상 스레드", outcome);

        assertThat(outcome.maxInFlight()).isGreaterThan(PLATFORM_THREADS);
        assertThat(outcome.maxConnectionWaiting()).isGreaterThan(PLATFORM_THREADS); // 스레드 수 제한이 사라졌다
        assertThat(outcome.connectionTimeouts()).isPositive();
        assertThat(outcome.succeeded() + outcome.connectionTimeouts()).isEqualTo(REQUESTS);
    }

    @Test
    @Order(3)
    @DisplayName("가상 스레드 + 세마포어(커넥션 수만큼): 커넥션 풀 앞이 아니라 세마포어 앞에서 기다려 모두 성공한다")
    void virtualThreadsWithBulkhead() throws Exception {
        Outcome outcome = run(Executors.newVirtualThreadPerTaskExecutor(), REQUESTS, bulkheadQueryService::query);
        record("가상 스레드 + 세마포어(10)", outcome);

        assertThat(outcome.succeeded()).isEqualTo(REQUESTS);
        assertThat(outcome.connectionTimeouts()).isZero();
    }

    private void record(String strategy, Outcome outcome) {
        report.add(strategy, REQUESTS, outcome.succeeded(), outcome.connectionTimeouts(), outcome.maxInFlight(),
                outcome.waitingPlaces(), outcome.pinnedEvents(), outcome.elapsedMillis());
    }

    /**
     * 요청을 모두 실행기에 넣어 두고 같은 출발 신호로 풀어 준다. 실행 중에는 1ms마다 어디서 몇 개가 기다리는지 기록한다.
     * 커넥션 대기 타임아웃은 결과로 세고, 그 밖의 예외는 테스트 실패로 다시 던진다.
     */
    private Outcome run(ExecutorService executor, int requests, Request request) throws Exception {
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger connectionTimeouts = new AtomicInteger();
        AtomicInteger inFlight = new AtomicInteger();
        CountDownLatch startLatch = new CountDownLatch(1);

        IntSupplier executorQueue = executor instanceof ThreadPoolExecutor pool ? () -> pool.getQueue().size() : () -> 0;
        Sampler inFlightMax = new Sampler(inFlight::get);
        Sampler executorQueueMax = new Sampler(executorQueue);
        Sampler semaphoreMax = new Sampler(bulkheadQueryService::waitingCount);
        Sampler connectionMax = new Sampler(connectionPool::getThreadsAwaitingConnection);
        Thread sampling = Thread.ofPlatform().daemon().start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                inFlightMax.sample();
                executorQueueMax.sample();
                semaphoreMax.sample();
                connectionMax.sample();
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });

        Path jfrFile = Files.createTempFile("virtual-thread-server", ".jfr");
        try (Recording recording = new Recording()) {
            recording.enable(PINNED_EVENT).withThreshold(Duration.ofMillis(1));
            recording.start();

            long elapsedMillis;
            try (executor) {
                List<Future<?>> futures = new ArrayList<>();
                for (int i = 0; i < requests; i++) {
                    futures.add(executor.submit(() -> {
                        startLatch.await();
                        inFlight.incrementAndGet();
                        try {
                            request.call();
                            succeeded.incrementAndGet();
                        } catch (CannotGetJdbcConnectionException e) {
                            connectionTimeouts.incrementAndGet(); // 커넥션 대기 시간을 넘겼다
                        } finally {
                            inFlight.decrementAndGet();
                        }
                        return null;
                    }));
                }
                long start = System.nanoTime();
                startLatch.countDown();
                for (Future<?> future : futures) {
                    future.get(120, TimeUnit.SECONDS);
                }
                elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            } finally {
                sampling.interrupt();
                sampling.join();
            }

            recording.stop();
            recording.dump(jfrFile);
            long pinnedEvents = RecordingFile.readAllEvents(jfrFile).stream()
                    .filter(event -> event.getEventType().getName().equals(PINNED_EVENT))
                    .count();
            return new Outcome(succeeded.get(), connectionTimeouts.get(), inFlightMax.max(), executorQueueMax.max(),
                    semaphoreMax.max(), connectionMax.max(), pinnedEvents, elapsedMillis);
        } finally {
            Files.deleteIfExists(jfrFile);
        }
    }

    /** 값의 최댓값을 기록한다 (샘플링 스레드 하나에서만 쓴다) */
    private static final class Sampler {

        private final IntSupplier value;
        private int max;

        Sampler(IntSupplier value) {
            this.value = value;
        }

        void sample() {
            max = Math.max(max, value.getAsInt());
        }

        int max() {
            return max;
        }
    }
}
