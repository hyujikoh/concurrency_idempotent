package hyujik.concurrent.infra.payment;

import hyujik.concurrent.infra.payment.PaymentResult.Completed;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

/**
 * 1단계에서 정답이었던 방식(ConcurrentHashMap.computeIfAbsent)을 그대로 서버에 올린 경우.
 * 캐시가 서버마다 따로 있으므로, 같은 키 요청이 서버 2대로 나뉘면 서버마다 한 번씩 결제한다.
 */
@Service
public class JvmCacheIdempotencyService implements IdempotentPaymentService {

    private final Map<String, Long> processed = new ConcurrentHashMap<>();
    private final FakePaymentGateway paymentGateway;
    private final PaymentCreator paymentCreator;

    public JvmCacheIdempotencyService(FakePaymentGateway paymentGateway, PaymentCreator paymentCreator) {
        this.paymentGateway = paymentGateway;
        this.paymentCreator = paymentCreator;
    }

    @Override
    public PaymentResult pay(String idempotencyKey, PaymentCommand command) {
        long paymentId = processed.computeIfAbsent(idempotencyKey, key -> {
            paymentGateway.approve();
            return paymentCreator.create(key, command).getId();
        });
        return new Completed(paymentId);
    }
}
