package hyujik.concurrent.payment;

import java.time.LocalDateTime;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */

public class PaymentResponse {
    private final Long paymentId;
    private final int amount;
    private final String userId;
    private final LocalDateTime processedAt;

    private PaymentResponse(Long paymentId, int amount, String userId, LocalDateTime processedAt) {
        this.paymentId = paymentId;
        this.amount = amount;
        this.userId = userId;
        this.processedAt = processedAt;
    }

    public static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getAmount(),
                payment.getUserId(),
                payment.getCreatedAt()
        );
    }

    public Long getPaymentId() {
        return paymentId;
    }

    public int getAmount() {
        return amount;
    }

    public String getUserId() {
        return userId;
    }

    public LocalDateTime getProcessedAt() {
        return processedAt;
    }
}

