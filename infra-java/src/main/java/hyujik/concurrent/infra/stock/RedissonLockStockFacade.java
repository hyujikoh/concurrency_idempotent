package hyujik.concurrent.infra.stock;

import java.util.concurrent.TimeUnit;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * Redisson 분산 락으로 감싼 뒤 안에서 "락 없음" 로직을 실행한다.
 *
 * <p>Redisson은 락이 풀릴 때 Redis pub/sub으로 기다리는 쪽에 알려 주므로, 스핀 락처럼 계속 묻지 않는다.
 * 점유 시간(leaseTime)을 주지 않으면 watchdog이 락을 잡은 동안 만료 시간을 자동으로 늘려 준다.
 */
@Component
public class RedissonLockStockFacade implements StockDecreaser {

    private static final long WAIT_SECONDS = 30;

    private final RedissonClient redissonClient;
    private final StockService stockService;

    public RedissonLockStockFacade(RedissonClient redissonClient, StockService stockService) {
        this.redissonClient = redissonClient;
        this.stockService = stockService;
    }

    @Override
    public boolean decrease(long productId, int quantity) {
        RLock lock = redissonClient.getLock("lock:stock:" + productId);
        try {
            if (!lock.tryLock(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("락 획득 대기 시간 초과: " + productId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("락 대기 중 인터럽트", e);
        }

        try {
            return stockService.decrease(productId, quantity); // 커밋까지 끝난 뒤 락을 푼다
        } finally {
            lock.unlock();
        }
    }
}
