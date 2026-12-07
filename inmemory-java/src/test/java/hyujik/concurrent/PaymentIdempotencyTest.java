package hyujik.concurrent;

import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import hyujik.concurrent.service.AsyncPaymentService;
import hyujik.concurrent.service.AtomicPaymentService;
import hyujik.concurrent.service.ConcurrentHashMapPaymentService;
import hyujik.concurrent.service.LockPaymentService;
import hyujik.concurrent.service.PaymentService;
import hyujik.concurrent.service.SynchronizedPaymentService;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 시나리오 3. 결제 멱등성
 *
 * <p>같은 멱등성 키로 결제 요청이 여러 번 들어와도 결제는 한 번만 일어나야 하고,
 * 모든 호출자는 같은 결제 결과(paymentId)를 받아야 합니다.
 *
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
class PaymentIdempotencyTest {

    private static final int REQUEST_COUNT = 100;

    @Test
    @DisplayName("동일한 멱등성 키로 2번 순차 요청하면 1번만 처리")
    void 멱등성_키_테스트() {
        // Given
        PaymentRepository repository = new PaymentRepository();
        PaymentService service = new PaymentService(repository);

        PaymentRequest request = new PaymentRequest(10000, "user_123");
        String idempotencyKey = "payment_001";

        // When: 동일한 키로 2번 요청
        PaymentResponse response1 = service.pay(request, idempotencyKey);
        PaymentResponse response2 = service.pay(request, idempotencyKey);

        // Then: 결제는 1번만 처리
        assertEquals(1, repository.countByUserId("user_123"));
        assertEquals(response1.getPaymentId(), response2.getPaymentId());
    }

    @Test
    @DisplayName("보호 장치가 없으면 같은 키로 동시에 요청할 때 결제가 여러 번 일어난다")
    void 멱등성_동시성_문제_재현_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        PaymentService service = new PaymentService(repository);
        PaymentRequest request = new PaymentRequest(10000, "user_unsafe");

        // When: 100개 스레드가 동시에 같은 키로 요청
        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT, () -> service.pay(request, "unsafe_pay_001"));

        // Then: containsKey 확인과 put 사이에 여러 스레드가 끼어들어 중복 결제가 생긴다
        int paymentCount = repository.countByUserId("user_unsafe");
        System.out.printf("[보호 없음] 같은 키 %d건 동시 요청 → 결제 %d건%n", REQUEST_COUNT, paymentCount);
        assertTrue(paymentCount > 1, "중복 결제가 발생할 것으로 기대했지만 " + paymentCount + "건");
    }

    @Test
    @DisplayName("synchronized: 같은 키 동시 요청 100건 → 결제 1건, 모두 같은 응답")
    void synchronized_멱등성_동시성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        SynchronizedPaymentService service = new SynchronizedPaymentService(repository);
        PaymentRequest request = new PaymentRequest(5000, "user_sync");
        Queue<PaymentResponse> responses = new ConcurrentLinkedQueue<>();

        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT,
                () -> responses.add(service.pay(request, "pay_001")));

        assertPaidOnce(repository, "user_sync", responses);
    }

    @Test
    @DisplayName("ReentrantLock: 같은 키 동시 요청 100건 → 결제 1건, 모두 같은 응답")
    void reentrantLock_멱등성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        LockPaymentService service = new LockPaymentService(repository);
        PaymentRequest request = new PaymentRequest(15000, "user_lock");
        Queue<PaymentResponse> responses = new ConcurrentLinkedQueue<>();

        // 락 대기 타임아웃(TimeoutException)이 나면 헬퍼가 테스트를 실패시킨다
        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT,
                () -> responses.add(service.pay(request, "lock_pay_001")));

        assertPaidOnce(repository, "user_lock", responses);
    }

    @Test
    @DisplayName("BlockingQueue + 워커 5개: 같은 키 동시 요청 100건 → 결제 1건, 모두 같은 응답")
    void async_멱등성_테스트() throws Exception {
        PaymentRepository repository = new PaymentRepository();
        AsyncPaymentService service = new AsyncPaymentService(repository);
        PaymentRequest request = new PaymentRequest(20000, "user_async");
        Queue<CompletableFuture<PaymentResponse>> futures = new ConcurrentLinkedQueue<>();

        try {
            // When: 100개 스레드가 동시에 큐에 요청을 넣음
            ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT,
                    () -> futures.add(service.pay(request, "async_pay_001")));

            // 모든 요청 완료 대기
            Queue<PaymentResponse> responses = new ConcurrentLinkedQueue<>();
            for (CompletableFuture<PaymentResponse> future : futures) {
                responses.add(future.get(5, TimeUnit.SECONDS));
            }

            assertPaidOnce(repository, "user_async", responses);
        } finally {
            service.shutdown(); // 실패해도 워커 스레드를 정리
        }
    }

    @Test
    @DisplayName("ConcurrentHashMap.computeIfAbsent: 같은 키 동시 요청 100건 → 결제 1건, 모두 같은 응답")
    void atomic_멱등성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        AtomicPaymentService service = new AtomicPaymentService(repository);
        PaymentRequest request = new PaymentRequest(12000, "user_atomic");
        Queue<PaymentResponse> responses = new ConcurrentLinkedQueue<>();

        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT,
                () -> responses.add(service.pay(request, "atomic_pay_001")));

        assertPaidOnce(repository, "user_atomic", responses);
        assertEquals(1, service.getProcessedCount());
    }

    @Test
    @DisplayName("ConcurrentHashMap.compute: 키 3개에 동시 요청 90건 → 키마다 결제 1건")
    void concurrentHashMap_멱등성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        ConcurrentHashMapPaymentService service = new ConcurrentHashMapPaymentService(repository);

        // 스레드 번호로 키를 고르게 나눈다 (키마다 정확히 30건)
        List<String> keys = List.of("pay_1", "pay_2", "pay_3");

        ConcurrencyTestHelper.executeConcurrently(90, index -> {
            String key = keys.get(index % keys.size());
            service.pay(new PaymentRequest(5000, "user_" + key), key);
        });

        // 각 키당 1번씩만 처리 (총 3건)
        for (String key : keys) {
            assertEquals(1, repository.countByUserId("user_" + key), key + " 결제 건수");
        }
    }

    private static void assertPaidOnce(PaymentRepository repository, String userId,
                                       Queue<PaymentResponse> responses) {
        Set<Long> paymentIds = responses.stream()
                .map(PaymentResponse::getPaymentId)
                .collect(Collectors.toCollection(ConcurrentHashMap::newKeySet));

        assertEquals(REQUEST_COUNT, responses.size(), "모든 요청이 응답을 받아야 한다");
        assertEquals(1, repository.countByUserId(userId), "결제는 1건이어야 한다");
        assertEquals(1, paymentIds.size(), "모든 호출자가 같은 paymentId를 받아야 한다");
    }
}
