package hyujik.concurrent.infra.payment;

public record PaymentCommand(String userId, int amount) {
}
