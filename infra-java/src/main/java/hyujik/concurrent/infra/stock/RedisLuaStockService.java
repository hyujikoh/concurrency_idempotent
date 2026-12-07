package hyujik.concurrent.infra.stock;

import java.util.List;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * 재고 숫자 자체를 Redis에 두고 Lua 스크립트로 "확인 + 차감"을 한 번에 실행한다.
 *
 * <p>Redis는 명령(스크립트 포함)을 한 번에 하나씩 실행하므로 스크립트 전체가 원자적이다. 락이 필요 없다.
 * 대신 DB에는 반영되지 않으므로, 실제 서비스에서는 주문 저장이나 DB 동기화를 따로 설계해야 한다.
 */
@Service
public class RedisLuaStockService implements StockDecreaser {

    private static final DefaultRedisScript<Long> DECREASE_SCRIPT = new DefaultRedisScript<>("""
            local stock = tonumber(redis.call('GET', KEYS[1]) or '0')
            local quantity = tonumber(ARGV[1])
            if stock < quantity then
                return -1
            end
            return redis.call('DECRBY', KEYS[1], quantity)
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisLuaStockService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean decrease(long productId, int quantity) {
        Long remaining = redisTemplate.execute(DECREASE_SCRIPT, List.of(key(productId)), String.valueOf(quantity));
        return remaining != null && remaining >= 0;
    }

    public void initialize(long productId, int quantity) {
        redisTemplate.opsForValue().set(key(productId), String.valueOf(quantity));
    }

    public int remaining(long productId) {
        String value = redisTemplate.opsForValue().get(key(productId));
        return value == null ? 0 : Integer.parseInt(value);
    }

    private static String key(long productId) {
        return "stock:" + productId;
    }
}
