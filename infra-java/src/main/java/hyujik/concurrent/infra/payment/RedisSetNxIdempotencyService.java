package hyujik.concurrent.infra.payment;

import hyujik.concurrent.infra.payment.PaymentResult.Completed;
import hyujik.concurrent.infra.payment.PaymentResult.InProgress;
import java.time.Duration;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis SET NX로 먼저 "자리"를 잡는다.
 *
 * <p>DB 유일성 제약과 같은 원리지만 DB까지 가지 않아 빠르다. 대신 Redis와 DB는 하나의 트랜잭션이 아니다.
 * 키가 만료되거나 Redis 데이터가 사라지면 중복을 막지 못하므로, 실무에서는 DB 유일성 제약을 최종 안전장치로 함께 둔다.
 */
@Service
public class RedisSetNxIdempotencyService implements IdempotentPaymentService {

    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final Duration PROCESSING_TTL = Duration.ofSeconds(30); // 처리 중 서버가 죽어도 30초 뒤 다시 시도 가능
    private static final Duration RESULT_TTL = Duration.ofHours(24);       // 완료된 결과를 재사용하는 기간

    private final StringRedisTemplate redisTemplate;
    private final FakePaymentGateway paymentGateway;
    private final PaymentCreator paymentCreator;

    public RedisSetNxIdempotencyService(StringRedisTemplate redisTemplate,
                                        FakePaymentGateway paymentGateway,
                                        PaymentCreator paymentCreator) {
        this.redisTemplate = redisTemplate;
        this.paymentGateway = paymentGateway;
        this.paymentCreator = paymentCreator;
    }

    @Override
    public PaymentResult pay(String idempotencyKey, PaymentCommand command) {
        String redisKey = "idempotency:" + idempotencyKey;

        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(redisKey, IN_PROGRESS, PROCESSING_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            String value = redisTemplate.opsForValue().get(redisKey);
            return (value == null || IN_PROGRESS.equals(value)) ? new InProgress() : new Completed(Long.parseLong(value));
        }

        try {
            paymentGateway.approve();
            Payment payment = paymentCreator.create(idempotencyKey, command);
            redisTemplate.opsForValue().set(redisKey, String.valueOf(payment.getId()), RESULT_TTL);
            return new Completed(payment.getId());
        } catch (RuntimeException e) {
            redisTemplate.delete(redisKey); // 실패하면 자리를 비워 다시 시도할 수 있게 한다
            throw e;
        }
    }
}
