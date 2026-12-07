package hyujik.concurrent.service;

import hyujik.concurrent.payment.Payment;
import hyujik.concurrent.payment.PaymentGateway;
import hyujik.concurrent.payment.PaymentRepository;
import hyujik.concurrent.payment.PaymentRequest;
import hyujik.concurrent.payment.PaymentResponse;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */

public class PaymentService {

    // 처리된 요청 캐시
    private final Map<String, PaymentResponse> processedRequests
            = new ConcurrentHashMap<>();

    public PaymentService(PaymentRepository paymentRepository) {
        this.paymentRepository = paymentRepository;
    }

    private final PaymentRepository paymentRepository;

    public PaymentResponse pay(PaymentRequest request, String idempotencyKey) {

        // 1. 이미 처리된 요청인지 확인
        //    주의: 확인(containsKey)과 저장(put)이 따로 일어나므로 동시 요청에는 안전하지 않다 (check-then-act)
        if (processedRequests.containsKey(idempotencyKey)) {
            return processedRequests.get(idempotencyKey);
        }

        // 2. 신규 요청 처리
        PaymentGateway.approve(); // 외부 PG 승인 (1ms)
        Payment payment = Payment.create(
                request.getAmount(),
                request.getUserId()
        );

        paymentRepository.save(payment);

        // 3. 응답 생성 및 캐싱
        PaymentResponse response = PaymentResponse.from(payment);
        processedRequests.put(idempotencyKey, response);

        return response;
    }
}
