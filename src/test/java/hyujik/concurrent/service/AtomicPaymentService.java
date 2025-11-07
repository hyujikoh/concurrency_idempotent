package hyujik.concurrent.service;

import hyujik.concurrent.payment.Payment;
import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Service;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
@Service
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

        PaymentResponse existingResponse = processedRequests.computeIfAbsent(
                idempotencyKey,
                key -> {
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


        if (existingResponse != null) {
            return existingResponse;
        }

        return processedRequests.get(idempotencyKey);
    }

    public int getProcessedCount() {
        return paymentCount.get();
    }
}

