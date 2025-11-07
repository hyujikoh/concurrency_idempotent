package hyujik.concurrent.payment;

import java.util.concurrent.CompletableFuture;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class PaymentTask {
    private final PaymentRequest request;
    private final String idempotencyKey;
    private final CompletableFuture<PaymentResponse> future;

    public PaymentTask(PaymentRequest request, String idempotencyKey) {
        this.request = request;
        this.idempotencyKey = idempotencyKey;
        this.future = new CompletableFuture<>();
    }

    public void complete(PaymentResponse response) {
        future.complete(response);
    }

    public void completeExceptionally(Throwable ex) {
        future.completeExceptionally(ex);
    }

    public PaymentRequest getRequest() {
        return request;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public CompletableFuture<PaymentResponse> getFuture() {
        return future;
    }
}

