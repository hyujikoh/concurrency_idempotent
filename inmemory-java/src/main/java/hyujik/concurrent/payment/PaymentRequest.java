package hyujik.concurrent.payment;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class PaymentRequest {
    private final int amount;
    private final String userId;

    public PaymentRequest(int amount, String userId) {
        this.amount = amount;
        this.userId = userId;
    }

    public int getAmount() {
        return amount;
    }

    public String getUserId() {
        return userId;
    }
}
