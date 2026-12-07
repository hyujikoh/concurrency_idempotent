package hyujik.concurrent.infra.payment;

/**
 * 결제 요청의 결과.
 * 같은 키의 결제가 아직 처리 중이면 InProgress를 돌려준다 (클라이언트는 잠시 뒤 같은 키로 다시 요청한다. HTTP라면 409)
 */
public sealed interface PaymentResult {

    record Completed(long paymentId) implements PaymentResult {
    }

    record InProgress() implements PaymentResult {
    }
}
