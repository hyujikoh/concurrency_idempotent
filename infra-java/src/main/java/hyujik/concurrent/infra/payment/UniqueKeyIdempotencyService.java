package hyujik.concurrent.infra.payment;

import hyujik.concurrent.infra.payment.PaymentResult.Completed;
import hyujik.concurrent.infra.payment.PaymentResult.InProgress;
import java.util.Map;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * DB 유일성 제약으로 먼저 "자리"를 잡는다 (insert-first).
 *
 * <ol>
 *     <li>idempotency_record에 (키, IN_PROGRESS)를 INSERT한다. 키가 PRIMARY KEY라서 동시에 들어온 요청 중 하나만 성공한다.</li>
 *     <li>성공한 요청만 결제하고, 결제 저장과 COMPLETED 표시를 한 트랜잭션으로 묶는다.</li>
 *     <li>INSERT에 실패한(DuplicateKeyException) 요청은 기록을 읽어 완료된 결과를 돌려주거나, 아직 처리 중이라고 답한다.</li>
 * </ol>
 *
 * <p>JPA save()를 쓰지 않은 이유: ID를 직접 정하는 엔티티는 save()가 merge로 동작해 SELECT 후 UPDATE할 수 있어서,
 * 중복 INSERT 예외에 기대는 이 방식과 맞지 않는다.
 */
@Service
public class UniqueKeyIdempotencyService implements IdempotentPaymentService {

    private final JdbcTemplate jdbcTemplate;
    private final FakePaymentGateway paymentGateway;
    private final PaymentCreator paymentCreator;

    public UniqueKeyIdempotencyService(JdbcTemplate jdbcTemplate,
                                       FakePaymentGateway paymentGateway,
                                       PaymentCreator paymentCreator) {
        this.jdbcTemplate = jdbcTemplate;
        this.paymentGateway = paymentGateway;
        this.paymentCreator = paymentCreator;
    }

    @Override
    public PaymentResult pay(String idempotencyKey, PaymentCommand command) {
        try {
            jdbcTemplate.update(
                    "INSERT INTO idempotency_record (idempotency_key, status, created_at) VALUES (?, 'IN_PROGRESS', NOW(6))",
                    idempotencyKey);
        } catch (DuplicateKeyException e) {
            return currentResult(idempotencyKey); // 다른 요청이 먼저 자리를 잡았다
        }

        try {
            paymentGateway.approve();
            return new Completed(paymentCreator.createAndComplete(idempotencyKey, command).getId());
        } catch (RuntimeException e) {
            // 결제에 실패하면 자리를 비워 같은 키로 다시 시도할 수 있게 한다
            jdbcTemplate.update(
                    "DELETE FROM idempotency_record WHERE idempotency_key = ? AND status = 'IN_PROGRESS'",
                    idempotencyKey);
            throw e;
        }
    }

    private PaymentResult currentResult(String idempotencyKey) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, payment_id FROM idempotency_record WHERE idempotency_key = ?", idempotencyKey);
        if ("COMPLETED".equals(row.get("status"))) {
            return new Completed(((Number) row.get("payment_id")).longValue());
        }
        return new InProgress();
    }
}
