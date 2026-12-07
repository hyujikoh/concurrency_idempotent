package hyujik.concurrent.infra.lock

import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.DefaultRedisScript
import org.springframework.stereotype.Component

/**
 * Redis SET NX(Lettuce)로 직접 만든 스핀 락.
 * 락을 못 잡으면 잠깐 쉬었다가 다시 SET NX를 보낸다. 기다리는 동안 보낸 요청 수를 [attempts]로 센다.
 */
@Component
class RedisSpinLock(private val redisTemplate: StringRedisTemplate) {

    private val attempts = AtomicLong()

    fun <T> executeWithLock(key: String, action: () -> T): T {
        val token = UUID.randomUUID().toString()
        val deadline = System.nanoTime() + WAIT_TIMEOUT_NANOS

        while (!tryAcquire(key, token)) {
            check(System.nanoTime() <= deadline) { "락 획득 대기 시간 초과: $key" }
            Thread.sleep(RETRY_INTERVAL_MILLIS)
        }

        try {
            return action()
        } finally {
            redisTemplate.execute(UNLOCK_SCRIPT, listOf(key), token)
        }
    }

    /** SET NX를 보낸 횟수 (Redis 부하 지표) */
    fun attempts(): Long = attempts.get()

    fun resetAttempts() = attempts.set(0)

    private fun tryAcquire(key: String, token: String): Boolean {
        attempts.incrementAndGet()
        return redisTemplate.opsForValue().setIfAbsent(key, token, LEASE_TIME) == true
    }

    private companion object {
        val LEASE_TIME: Duration = Duration.ofSeconds(3) // 락을 잡은 서버가 죽어도 3초 뒤 자동 해제
        val WAIT_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(30)
        const val RETRY_INTERVAL_MILLIS = 20L

        // 내가 건 락일 때만 지운다. 그냥 DEL하면 만료 후 다른 서버가 다시 잡은 락을 지울 수 있다
        val UNLOCK_SCRIPT = DefaultRedisScript(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long::class.javaObjectType, // Long::class.java는 원시 타입 long이라 Redis 결과 변환에 쓸 수 없다
        )
    }
}
