package hyujik.concurrent;


import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import hyujik.concurrent.service.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class RaceTest {

    @Test
    @DisplayName("동일한 멱등성 키로 2번 요청해도 1번만 처리")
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
    @DisplayName("synchronized 키 동시성 테스트")
    void synchronized_멱등성_동시성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        SynchronizedPaymentService service = new SynchronizedPaymentService(repository);

        String idempotencyKey = "pay_001";
        PaymentRequest request = new PaymentRequest(5000, "user_sync");

        // 10개 스레드가 동시에 같은 키로 요청
        AtomicInteger successCount = new AtomicInteger(0);

        ConcurrencyTestHelper.executeConcurrently(10, () -> {
            try {
                service.pay(request, idempotencyKey);
                successCount.incrementAndGet();
            } catch (Exception e) {
                // 예외 처리 (필요시)
            }
        });

        // Then: 결제는 1번만 처리
        assertEquals(1, repository.countByUserId("user_sync"));
        assertEquals(10, successCount.get());
    }


    @Test
    @DisplayName("ReentrantLock 키 멱등성 테스트")
    void reentrantLock_멱등성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        LockPaymentService service = new LockPaymentService(repository);

        String idempotencyKey = "lock_pay_001";
        PaymentRequest request = new PaymentRequest(15000, "user_lock");

        ConcurrencyTestHelper.executeConcurrently(10, () -> {
            try {
                service.pay(request, idempotencyKey);
            } catch (Exception e) {
                // 무시
            }
        });

        assertEquals(1, repository.countByUserId("user_lock"));
    }

    // 실패 테스트
    @Test
    void async_멱등성_테스트() throws InterruptedException, ExecutionException, TimeoutException {
        PaymentRepository repository = new PaymentRepository();
        AsyncPaymentService service = new AsyncPaymentService(repository);

        String idempotencyKey = "async_pay_001";
        PaymentRequest request = new PaymentRequest(20000, "user_async");

        // 여러 번 비동기 요청
        List<CompletableFuture<PaymentResponse>> futures = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            CompletableFuture<PaymentResponse> future = service.pay(request, idempotencyKey);
            futures.add(future);
        }

        // 모든 요청 완료 대기
        for (CompletableFuture<PaymentResponse> future : futures) {
            future.get(5, TimeUnit.SECONDS);
        }

        // Then: 결제는 1번만 처리
        assertEquals(1, repository.countByUserId("user_async"));

        service.shutdown();
    }


    @Test
    void atomic_멱등성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        AtomicPaymentService service = new AtomicPaymentService(repository);

        String idempotencyKey = "atomic_pay_001";
        PaymentRequest request = new PaymentRequest(12000, "user_atomic");

        ConcurrencyTestHelper.executeConcurrently(10, () -> {
            service.pay(request, idempotencyKey);
        });

        assertEquals(1, repository.countByUserId("user_atomic"));
        assertEquals(1, service.getProcessedCount());
    }

    @Test
    void concurrentHashMap_멱등성_테스트() throws InterruptedException {
        PaymentRepository repository = new PaymentRepository();
        ConcurrentHashMapPaymentService service =
                new ConcurrentHashMapPaymentService(repository);

        // 여러 키로 동시 요청
        List<String> keys = Arrays.asList("pay_1", "pay_2", "pay_3");

        ConcurrencyTestHelper.executeConcurrently(30, () -> {
            String key = keys.get((int) (Math.random() * keys.size()));
            PaymentRequest request = new PaymentRequest(5000, "user_" + key);
            service.pay(request, key);
        });

        // 각 키당 1번씩만 처리 (총 3건)
        int total = repository.countByUserId("user_pay_1") +
                repository.countByUserId("user_pay_2") +
                repository.countByUserId("user_pay_3");

        assertEquals(3, total);
    }


}
