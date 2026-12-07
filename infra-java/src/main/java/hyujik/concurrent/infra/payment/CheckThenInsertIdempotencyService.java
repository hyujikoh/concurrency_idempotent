package hyujik.concurrent.infra.payment;

import hyujik.concurrent.infra.payment.PaymentResult.Completed;
import java.util.Optional;

import org.springframework.stereotype.Service;

/**
 * DB에서 먼저 조회하고, 없으면 결제 후 저장한다.
 * 조회와 저장 사이(PG 승인 10ms)에 같은 키의 다른 요청도 "없음"을 보고 들어오므로 중복 결제가 생긴다.
 */
@Service
public class CheckThenInsertIdempotencyService implements IdempotentPaymentService {

    private final PaymentRepository paymentRepository;
    private final FakePaymentGateway paymentGateway;
    private final PaymentCreator paymentCreator;

    public CheckThenInsertIdempotencyService(PaymentRepository paymentRepository,
                                             FakePaymentGateway paymentGateway,
                                             PaymentCreator paymentCreator) {
        this.paymentRepository = paymentRepository;
        this.paymentGateway = paymentGateway;
        this.paymentCreator = paymentCreator;
    }

    @Override
    public PaymentResult pay(String idempotencyKey, PaymentCommand command) {
        Optional<Payment> existing = paymentRepository.findFirstByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return new Completed(existing.get().getId());
        }

        paymentGateway.approve();
        return new Completed(paymentCreator.create(idempotencyKey, command).getId());
    }
}
