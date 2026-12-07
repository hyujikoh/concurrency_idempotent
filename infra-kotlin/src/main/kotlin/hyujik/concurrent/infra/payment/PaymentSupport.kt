package hyujik.concurrent.infra.payment

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 결제 대행사(PG) 승인 호출을 흉내 낸다 (10ms).
 * "이미 결제했는지 확인"과 "결제 저장" 사이에 시간이 걸리는 실제 상황을 만든다.
 */
@Component
class FakePaymentGateway {
    fun approve() = Thread.sleep(10)
}

/** 결제 행을 저장하는 트랜잭션 단위 작업 */
@Service
class PaymentCreator(
    private val paymentRepository: PaymentRepository,
    private val jdbcTemplate: JdbcTemplate,
) {

    @Transactional
    fun create(idempotencyKey: String, command: PaymentCommand): Payment =
        paymentRepository.save(Payment(idempotencyKey, command.userId, command.amount))

    /** 결제 저장과 멱등성 기록 완료 표시를 한 트랜잭션으로 묶는다 (둘 중 하나만 반영되는 일이 없게) */
    @Transactional
    fun createAndComplete(idempotencyKey: String, command: PaymentCommand): Payment {
        val payment = paymentRepository.save(Payment(idempotencyKey, command.userId, command.amount))
        jdbcTemplate.update(
            "UPDATE idempotency_record SET status = 'COMPLETED', payment_id = ? WHERE idempotency_key = ?",
            payment.id, idempotencyKey,
        )
        return payment
    }
}
