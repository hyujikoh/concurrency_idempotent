package hyujik.concurrent.payment

import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicLong

class Payment private constructor(
    val id: Long,
    val amount: Int,
    val userId: String,
    val createdAt: LocalDateTime,
) {
    companion object {
        // 동시에 생성해도 겹치지 않는 ID (실무에서는 DB 시퀀스 사용)
        private val sequence = AtomicLong()

        fun create(amount: Int, userId: String): Payment =
            Payment(sequence.incrementAndGet(), amount, userId, LocalDateTime.now())
    }
}

data class PaymentRequest(val amount: Int, val userId: String)

data class PaymentResponse(
    val paymentId: Long,
    val amount: Int,
    val userId: String,
    val processedAt: LocalDateTime,
) {
    companion object {
        fun from(payment: Payment) = PaymentResponse(payment.id, payment.amount, payment.userId, payment.createdAt)
    }
}
