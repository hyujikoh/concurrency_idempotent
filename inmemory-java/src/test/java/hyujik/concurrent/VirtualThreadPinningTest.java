package hyujik.concurrent;

import hyujik.concurrent.virtualthread.LockStockReservation;
import hyujik.concurrent.virtualthread.StockReservation;
import hyujik.concurrent.virtualthread.SynchronizedStockReservation;
import hyujik.concurrent.virtualthread.WarehouseApi;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 시나리오 4. 가상 스레드와 synchronized 고정(pinning)
 *
 * <p>가상 스레드는 I/O를 기다리는 동안 캐리어 스레드(실제 OS 스레드)에서 내려와, 캐리어를 다른 가상 스레드에 넘긴다.
 * 그래서 캐리어 몇 개로 가상 스레드 수천 개를 돌릴 수 있다. 그런데 JDK 21~23에서는 synchronized 안에서 기다리거나
 * synchronized에 들어가려고 기다리는 동안 내려오지 못한다(고정). 캐리어가 모두 고정되면 락과 상관없는 요청까지 멈춘다.
 *
 * <p>실험: 락 안에서 외부 API(20ms)를 호출하는 예약 요청 20개를 먼저 보내고, 락과 상관없는 요청 100개(1ms I/O)를
 * 바로 뒤에 보낸다. 상관없는 요청이 모두 끝나기까지 걸린 시간과, JFR이 기록한 고정 이벤트 수를 잰다.
 *
 * <p>캐리어 수는 build.gradle에서 4개로 고정했다 (jdk.virtualThreadScheduler.parallelism=4).
 * 같은 테스트를 JDK 25에서도 돌린다: {@code ./gradlew :inmemory-java:testOnJdk25}
 */
class VirtualThreadPinningTest {

    private static final int RESERVATION_REQUESTS = 20;
    private static final int OTHER_REQUESTS = 100;
    private static final Duration WAREHOUSE_LATENCY = Duration.ofMillis(20);

    /** 상관없는 요청 100개가 이 시간 안에 끝나면 "밀리지 않았다"고 본다 (고정되면 수백 ms가 걸린다) */
    private static final long NOT_DELAYED_MILLIS = 100;

    /** JDK 24부터 synchronized가 가상 스레드를 고정하지 않는다 (JEP 491) */
    private static final boolean SYNCHRONIZED_UNPINNED = Runtime.version().feature() >= 24;

    private static final String PINNED_EVENT = "jdk.VirtualThreadPinned";

    /**
     * 락 안에서 I/O를 기다려 생긴 고정만 센다. JDK 24 이상에서도 남아 있는 고정(처음 쓰는 클래스의 초기화를
     * 기다리는 경우 등)은 0ms에 가깝게 끝나므로 이 기준으로 걸러진다.
     */
    private static final Duration PINNED_THRESHOLD = Duration.ofMillis(10);

    @Test
    @DisplayName("synchronized 안에서 I/O를 기다리면 JDK 21에서는 캐리어가 고정되어 상관없는 요청까지 밀린다 (JDK 24 이상은 밀리지 않음)")
    void synchronized_가상_스레드_고정_테스트() throws Exception {
        Result result = measure(() -> new SynchronizedStockReservation(new WarehouseApi(WAREHOUSE_LATENCY)));
        result.print("synchronized");

        assertEquals(RESERVATION_REQUESTS, result.reserved());
        if (SYNCHRONIZED_UNPINNED) {
            assertEquals(0, result.pinnedEvents(), "JDK 24 이상에서는 synchronized 안에서 기다려도 고정되지 않아야 한다");
            assertTrue(result.otherRequestsMillis() < NOT_DELAYED_MILLIS, result::summary);
        } else {
            assertEquals(RESERVATION_REQUESTS, result.pinnedEvents(), "락 안에서 기다린 예약 요청마다 고정 이벤트가 하나씩 생긴다");
            assertTrue(result.otherRequestsMillis() > NOT_DELAYED_MILLIS, result::summary);
        }
    }

    @Test
    @DisplayName("ReentrantLock은 JDK 버전과 상관없이 기다리는 동안 캐리어를 놓아준다")
    void reentrantLock_가상_스레드_고정_없음_테스트() throws Exception {
        Result result = measure(() -> new LockStockReservation(new WarehouseApi(WAREHOUSE_LATENCY)));
        result.print("ReentrantLock");

        assertEquals(RESERVATION_REQUESTS, result.reserved());
        assertEquals(0, result.pinnedEvents());
        assertTrue(result.otherRequestsMillis() < NOT_DELAYED_MILLIS, result::summary);
    }

    private static Result measure(Supplier<StockReservation> reservations) throws Exception {
        warmUp(reservations.get()); // 클래스 로딩 · 초기화를 측정 밖에서 끝낸다

        StockReservation reservation = reservations.get();
        Path jfrFile = Files.createTempFile("virtual-thread-pinning", ".jfr");
        try (Recording recording = new Recording()) {
            recording.enable(PINNED_EVENT).withThreshold(PINNED_THRESHOLD);
            recording.start();

            long otherRequestsMillis;
            long totalMillis;
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                long start = System.nanoTime();
                List<Future<?>> reserving = IntStream.range(0, RESERVATION_REQUESTS)
                        .<Future<?>>mapToObj(i -> executor.submit(() -> {
                            reservation.reserve();
                            return null;
                        }))
                        .toList();
                List<Future<Long>> others = IntStream.range(0, OTHER_REQUESTS)
                        .mapToObj(i -> executor.submit(() -> {
                            Thread.sleep(1); // 락과 상관없는 요청 (짧은 I/O)
                            return System.nanoTime();
                        }))
                        .toList();

                long lastOtherFinishedAt = start;
                for (Future<Long> other : others) {
                    lastOtherFinishedAt = Math.max(lastOtherFinishedAt, other.get(30, TimeUnit.SECONDS));
                }
                for (Future<?> request : reserving) {
                    request.get(30, TimeUnit.SECONDS); // 작업 안의 예외는 여기서 다시 던져진다
                }
                otherRequestsMillis = TimeUnit.NANOSECONDS.toMillis(lastOtherFinishedAt - start);
                totalMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            }

            recording.stop();
            recording.dump(jfrFile);
            long pinnedEvents = RecordingFile.readAllEvents(jfrFile).stream()
                    .filter(event -> event.getEventType().getName().equals(PINNED_EVENT))
                    .count();
            return new Result(otherRequestsMillis, totalMillis, pinnedEvents, reservation.reservedCount());
        } finally {
            Files.deleteIfExists(jfrFile);
        }
    }

    private static void warmUp(StockReservation reservation) throws Exception {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = IntStream.range(0, 8)
                    .<Future<?>>mapToObj(i -> executor.submit(() -> {
                        reservation.reserve();
                        return null;
                    }))
                    .toList();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }
    }

    private record Result(long otherRequestsMillis, long totalMillis, long pinnedEvents, int reserved) {

        String summary() {
            return String.format("상관없는 요청 100개 %dms, 전체 %dms, 고정 이벤트 %d건, 예약 %d건",
                    otherRequestsMillis, totalMillis, pinnedEvents, reserved);
        }

        void print(String lockName) {
            System.out.printf("[가상 스레드 · JDK %d · 캐리어 %s개 · %s] %s%n",
                    Runtime.version().feature(),
                    System.getProperty("jdk.virtualThreadScheduler.parallelism", "기본값"),
                    lockName, summary());
        }
    }
}
