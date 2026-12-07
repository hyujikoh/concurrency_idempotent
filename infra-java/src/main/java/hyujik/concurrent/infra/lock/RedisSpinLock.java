package hyujik.concurrent.infra.lock;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis SET NX(Lettuce)로 직접 만든 스핀 락.
 *
 * <p>락을 못 잡으면 잠깐 쉬었다가 다시 SET NX를 보낸다. 구현은 단순하지만 기다리는 동안 Redis에 요청을 계속 보낸다.
 * 이 요청 수를 {@link #attempts()}로 세어 Redisson(구독 방식)과 비교한다.
 */
@Component
public class RedisSpinLock {

    private static final Duration LEASE_TIME = Duration.ofSeconds(3);   // 락을 잡은 서버가 죽어도 3초 뒤 자동 해제
    private static final long WAIT_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long RETRY_INTERVAL_MILLIS = 20;

    // 내가 건 락일 때만 지운다. 그냥 DEL하면 만료 후 다른 서버가 다시 잡은 락을 지울 수 있다
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final AtomicLong attempts = new AtomicLong();

    public RedisSpinLock(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public <T> T executeWithLock(String key, Supplier<T> action) {
        String token = UUID.randomUUID().toString();
        long deadline = System.nanoTime() + WAIT_TIMEOUT_NANOS;

        while (!tryAcquire(key, token)) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("락 획득 대기 시간 초과: " + key);
            }
            sleep(RETRY_INTERVAL_MILLIS);
        }

        try {
            return action.get();
        } finally {
            redisTemplate.execute(UNLOCK_SCRIPT, List.of(key), token);
        }
    }

    /** SET NX를 보낸 횟수 (Redis 부하 지표) */
    public long attempts() {
        return attempts.get();
    }

    public void resetAttempts() {
        attempts.set(0);
    }

    private boolean tryAcquire(String key, String token) {
        attempts.incrementAndGet();
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, token, LEASE_TIME));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("락 대기 중 인터럽트", e);
        }
    }
}
