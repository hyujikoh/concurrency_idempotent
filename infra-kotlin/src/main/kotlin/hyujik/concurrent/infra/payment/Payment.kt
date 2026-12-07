package hyujik.concurrent.infra.payment

import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime
import org.springframework.data.jpa.repository.JpaRepository

@Entity
@Table(name = "payment")
class Payment(
    val idempotencyKey: String,
    val userId: String,
    val amount: Int,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    val createdAt: LocalDateTime = LocalDateTime.now()
}

interface PaymentRepository : JpaRepository<Payment, Long> {

    fun findFirstByIdempotencyKey(idempotencyKey: String): Payment?

    fun countByIdempotencyKey(idempotencyKey: String): Long
}

data class PaymentCommand(val userId: String, val amount: Int)

/**
 * 결제 요청의 결과.
 * 같은 키의 결제가 아직 처리 중이면 InProgress를 돌려준다 (클라이언트는 잠시 뒤 같은 키로 다시 요청한다. HTTP라면 409)
 */
sealed interface PaymentResult {
    data class Completed(val paymentId: Long) : PaymentResult

    data object InProgress : PaymentResult
}

/** 멱등성 보장 전략. 같은 키로 여러 번 요청해도 결제는 한 번만 일어나야 한다 */
interface IdempotentPaymentService {
    fun pay(idempotencyKey: String, command: PaymentCommand): PaymentResult
}
