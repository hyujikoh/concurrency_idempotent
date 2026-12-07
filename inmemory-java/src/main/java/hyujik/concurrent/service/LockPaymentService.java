package hyujik.concurrent.service;

import hyujik.concurrent.payment.Payment;
import hyujik.concurrent.payment.PaymentGateway;
import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class LockPaymentService {

    private final Map<String, PaymentResponse> processedRequests = new HashMap<>();
    private final ReentrantLock lock = new ReentrantLock(true); // 공정성 모드
    private final PaymentRepository paymentRepository;

    public LockPaymentService(PaymentRepository paymentRepository) {
        this.paymentRepository = paymentRepository;
    }

    public PaymentResponse pay(PaymentRequest request, String idempotencyKey)
            throws InterruptedException, TimeoutException {

        // 2초 타임아웃으로 락 획득 시도
        if (!lock.tryLock(2, TimeUnit.SECONDS)) {
            throw new TimeoutException("결제 처리 대기 시간 초과");
        }

        try {
            if (processedRequests.containsKey(idempotencyKey)) {
                return processedRequests.get(idempotencyKey);
            }

            PaymentGateway.approve(); // 외부 PG 승인 (1ms)
            Payment payment = Payment.create(
                    request.getAmount(),
                    request.getUserId()
            );

            paymentRepository.save(payment);

            PaymentResponse response = PaymentResponse.from(payment);
            processedRequests.put(idempotencyKey, response);

            return response;
        } finally {
            lock.unlock(); // 반드시 해제
        }
    }
}

