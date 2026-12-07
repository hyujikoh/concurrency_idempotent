package hyujik.concurrent.service;

import hyujik.concurrent.payment.Payment;
import hyujik.concurrent.payment.PaymentGateway;
import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class ConcurrentHashMapPaymentService {

    // 자동으로 스레드 안전함
    private final ConcurrentHashMap<String, PaymentResponse> processedRequests
            = new ConcurrentHashMap<>();

    private final PaymentRepository paymentRepository;

    public ConcurrentHashMapPaymentService(PaymentRepository paymentRepository) {
        this.paymentRepository = paymentRepository;
    }

    public PaymentResponse pay(PaymentRequest request, String idempotencyKey) {

        return processedRequests.compute(idempotencyKey, (key, existingValue) -> {

            // 이미 처리된 요청
            if (existingValue != null) {
                return existingValue;
            }

            // 신규 요청 처리
            PaymentGateway.approve(); // 외부 PG 승인 (1ms)
            Payment payment = Payment.create(
                    request.getAmount(),
                    request.getUserId()
            );

            paymentRepository.save(payment);
            return PaymentResponse.from(payment);
        });
    }
}

