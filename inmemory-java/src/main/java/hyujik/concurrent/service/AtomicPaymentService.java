package hyujik.concurrent.service;

import hyujik.concurrent.payment.Payment;
import hyujik.concurrent.payment.PaymentGateway;
import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class AtomicPaymentService {

    private final Map<String, PaymentResponse> processedRequests
            = new ConcurrentHashMap<>();

    // 처리된 결제 카운트 (원자적 연산)
    private final AtomicInteger paymentCount = new AtomicInteger(0);
    private final PaymentRepository paymentRepository;

    public AtomicPaymentService(PaymentRepository paymentRepository) {
        this.paymentRepository = paymentRepository;
    }

    public PaymentResponse pay(PaymentRequest request, String idempotencyKey) {

        // computeIfAbsent: 같은 키에 대해 "확인 + 생성 + 저장"이 원자적으로 한 번만 실행된다
        return processedRequests.computeIfAbsent(
                idempotencyKey,
                key -> {
                    PaymentGateway.approve(); // 외부 PG 승인 (1ms)
                    Payment payment = Payment.create(
                            request.getAmount(),
                            request.getUserId()
                    );
                    paymentRepository.save(payment);

                    PaymentResponse response = PaymentResponse.from(payment);
                    paymentCount.incrementAndGet(); // 원자적 증가

                    return response;
                }
        );
    }

    public int getProcessedCount() {
        return paymentCount.get();
    }
}

