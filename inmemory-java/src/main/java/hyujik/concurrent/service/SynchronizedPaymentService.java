package hyujik.concurrent.service;

import hyujik.concurrent.payment.Payment;
import hyujik.concurrent.payment.PaymentGateway;
import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import java.util.HashMap;
import java.util.Map;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class SynchronizedPaymentService {

    private final Map<String, PaymentResponse> processedRequests = new HashMap<>();
    private final PaymentRepository paymentRepository;

    public SynchronizedPaymentService(PaymentRepository paymentRepository) {
        this.paymentRepository = paymentRepository;
    }

    // synchronized로 메서드 전체 보호
    public synchronized PaymentResponse pay(
            PaymentRequest request,
            String idempotencyKey
    ) {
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
    }
}

