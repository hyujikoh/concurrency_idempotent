package hyujik.concurrent.infra.payment;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 결제 행을 저장하는 트랜잭션 단위 작업 */
@Service
public class PaymentCreator {

    private final PaymentRepository paymentRepository;
    private final JdbcTemplate jdbcTemplate;

    public PaymentCreator(PaymentRepository paymentRepository, JdbcTemplate jdbcTemplate) {
        this.paymentRepository = paymentRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public Payment create(String idempotencyKey, PaymentCommand command) {
        return paymentRepository.save(new Payment(idempotencyKey, command.userId(), command.amount()));
    }

    /** 결제 저장과 멱등성 기록 완료 표시를 한 트랜잭션으로 묶는다 (둘 중 하나만 반영되는 일이 없게) */
    @Transactional
    public Payment createAndComplete(String idempotencyKey, PaymentCommand command) {
        Payment payment = paymentRepository.save(new Payment(idempotencyKey, command.userId(), command.amount()));
        jdbcTemplate.update(
                "UPDATE idempotency_record SET status = 'COMPLETED', payment_id = ? WHERE idempotency_key = ?",
                payment.getId(), idempotencyKey);
        return payment;
    }
}
