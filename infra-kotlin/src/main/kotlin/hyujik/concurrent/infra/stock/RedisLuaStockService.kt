package hyujik.concurrent.infra.stock

import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.DefaultRedisScript
import org.springframework.stereotype.Service

/**
 * 재고 숫자 자체를 Redis에 두고 Lua 스크립트로 "확인 + 차감"을 한 번에 실행한다.
 * Redis는 스크립트를 한 번에 하나씩 실행하므로 락이 필요 없다. 대신 DB에는 반영되지 않는다.
 */
@Service
class RedisLuaStockService(private val redisTemplate: StringRedisTemplate) : StockDecreaser {

    override fun decrease(productId: Long, quantity: Int): Boolean {
        val remaining: Long = redisTemplate.execute(DECREASE_SCRIPT, listOf(key(productId)), quantity.toString())
        return remaining >= 0 // 재고가 부족하면 스크립트가 -1을 돌려준다
    }

    fun initialize(productId: Long, quantity: Int) = redisTemplate.opsForValue().set(key(productId), quantity.toString())

    fun remaining(productId: Long): Int = redisTemplate.opsForValue().get(key(productId))?.toInt() ?: 0

    private fun key(productId: Long) = "stock:$productId"

    private companion object {
        val DECREASE_SCRIPT = DefaultRedisScript(
            """
            local stock = tonumber(redis.call('GET', KEYS[1]) or '0')
            local quantity = tonumber(ARGV[1])
            if stock < quantity then
                return -1
            end
            return redis.call('DECRBY', KEYS[1], quantity)
            """.trimIndent(),
            Long::class.javaObjectType,
        )
    }
}
