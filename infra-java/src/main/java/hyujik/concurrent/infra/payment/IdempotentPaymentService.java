package hyujik.concurrent.infra.payment;

/** 멱등성 보장 전략. 같은 키로 여러 번 요청해도 결제는 한 번만 일어나야 한다 */
public interface IdempotentPaymentService {

    PaymentResult pay(String idempotencyKey, PaymentCommand command);
}
