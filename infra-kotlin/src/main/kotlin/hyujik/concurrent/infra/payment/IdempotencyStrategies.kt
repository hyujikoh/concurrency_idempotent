package hyujik.concurrent.infra.payment

import hyujik.concurrent.infra.payment.PaymentResult.Completed
import hyujik.concurrent.infra.payment.PaymentResult.InProgress
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import org.springframework.dao.DuplicateKeyException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service

/**
 * 1단계에서 정답이었던 방식(ConcurrentHashMap.computeIfAbsent)을 그대로 서버에 올린 경우.
 * 캐시가 서버마다 따로 있으므로, 같은 키 요청이 서버 2대로 나뉘면 서버마다 한 번씩 결제한다.
 * (Kotlin의 getOrPut은 람다가 여러 번 실행될 수 있어 서버 1대에서도 중복 결제가 난다. 2단계 실험 참고)
 */
@Service
class JvmCacheIdempotencyService(
    private val paymentGateway: FakePaymentGateway,
    private val paymentCreator: PaymentCreator,
) : IdempotentPaymentService {

    private val processed = ConcurrentHashMap<String, Long>()

    override fun pay(idempotencyKey: String, command: PaymentCommand): PaymentResult {
        val paymentId = processed.computeIfAbsent(idempotencyKey) { key ->
            paymentGateway.approve()
            paymentCreator.create(key, command).id!!
        }
        return Completed(paymentId)
    }
}

/**
 * DB에서 먼저 조회하고, 없으면 결제 후 저장한다.
 * 조회와 저장 사이(PG 승인 10ms)에 같은 키의 다른 요청도 "없음"을 보고 들어오므로 중복 결제가 생긴다.
 */
@Service
class CheckThenInsertIdempotencyService(
    private val paymentRepository: PaymentRepository,
    private val paymentGateway: FakePaymentGateway,
    private val paymentCreator: PaymentCreator,
) : IdempotentPaymentService {

    override fun pay(idempotencyKey: String, command: PaymentCommand): PaymentResult {
        paymentRepository.findFirstByIdempotencyKey(idempotencyKey)?.let { return Completed(it.id!!) }

        paymentGateway.approve()
        return Completed(paymentCreator.create(idempotencyKey, command).id!!)
    }
}

/**
 * DB 유일성 제약으로 먼저 "자리"를 잡는다 (insert-first).
 * 1. idempotency_record에 (키, IN_PROGRESS)를 INSERT한다. 키가 PRIMARY KEY라서 동시에 들어온 요청 중 하나만 성공한다.
 * 2. 성공한 요청만 결제하고, 결제 저장과 COMPLETED 표시를 한 트랜잭션으로 묶는다.
 * 3. INSERT에 실패한 요청은 기록을 읽어 완료된 결과를 돌려주거나, 아직 처리 중이라고 답한다.
 */
@Service
class UniqueKeyIdempotencyService(
    private val jdbcTemplate: JdbcTemplate,
    private val paymentGateway: FakePaymentGateway,
    private val paymentCreator: PaymentCreator,
) : IdempotentPaymentService {

    override fun pay(idempotencyKey: String, command: PaymentCommand): PaymentResult {
        try {
            jdbcTemplate.update(
                "INSERT INTO idempotency_record (idempotency_key, status, created_at) VALUES (?, 'IN_PROGRESS', NOW(6))",
                idempotencyKey,
            )
        } catch (e: DuplicateKeyException) {
            return currentResult(idempotencyKey) // 다른 요청이 먼저 자리를 잡았다
        }

        return try {
            paymentGateway.approve()
            Completed(paymentCreator.createAndComplete(idempotencyKey, command).id!!)
        } catch (e: RuntimeException) {
            // 결제에 실패하면 자리를 비워 같은 키로 다시 시도할 수 있게 한다
            jdbcTemplate.update(
                "DELETE FROM idempotency_record WHERE idempotency_key = ? AND status = 'IN_PROGRESS'",
                idempotencyKey,
            )
            throw e
        }
    }

    private fun currentResult(idempotencyKey: String): PaymentResult {
        val row = jdbcTemplate.queryForMap(
            "SELECT status, payment_id FROM idempotency_record WHERE idempotency_key = ?",
            idempotencyKey,
        )
        return if (row["status"] == "COMPLETED") Completed((row["payment_id"] as Number).toLong()) else InProgress
    }
}

/**
 * Redis SET NX로 먼저 "자리"를 잡는다.
 * DB 유일성 제약과 같은 원리지만 DB까지 가지 않아 빠르다. 대신 Redis와 DB는 하나의 트랜잭션이 아니므로
 * 실무에서는 DB 유일성 제약을 최종 안전장치로 함께 둔다.
 */
@Service
class RedisSetNxIdempotencyService(
    private val redisTemplate: StringRedisTemplate,
    private val paymentGateway: FakePaymentGateway,
    private val paymentCreator: PaymentCreator,
) : IdempotentPaymentService {

    override fun pay(idempotencyKey: String, command: PaymentCommand): PaymentResult {
        val redisKey = "idempotency:$idempotencyKey"

        val acquired = redisTemplate.opsForValue().setIfAbsent(redisKey, IN_PROGRESS_VALUE, PROCESSING_TTL) == true
        if (!acquired) {
            val value = redisTemplate.opsForValue().get(redisKey)
            return if (value == null || value == IN_PROGRESS_VALUE) InProgress else Completed(value.toLong())
        }

        return try {
            paymentGateway.approve()
            val payment = paymentCreator.create(idempotencyKey, command)
            redisTemplate.opsForValue().set(redisKey, payment.id.toString(), RESULT_TTL)
            Completed(payment.id!!)
        } catch (e: RuntimeException) {
            redisTemplate.delete(redisKey) // 실패하면 자리를 비워 다시 시도할 수 있게 한다
            throw e
        }
    }

    private companion object {
        const val IN_PROGRESS_VALUE = "IN_PROGRESS"
        val PROCESSING_TTL: Duration = Duration.ofSeconds(30) // 처리 중 서버가 죽어도 30초 뒤 다시 시도 가능
        val RESULT_TTL: Duration = Duration.ofHours(24)       // 완료된 결과를 재사용하는 기간
    }
}
