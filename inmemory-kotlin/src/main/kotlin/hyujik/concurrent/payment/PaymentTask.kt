package hyujik.concurrent.payment

import java.util.concurrent.CompletableFuture

class PaymentTask(val request: PaymentRequest, val idempotencyKey: String) {
    val future = CompletableFuture<PaymentResponse>()
}
