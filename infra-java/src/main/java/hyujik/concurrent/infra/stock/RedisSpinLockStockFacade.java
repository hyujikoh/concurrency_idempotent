package hyujik.concurrent.infra.stock;

import hyujik.concurrent.infra.lock.RedisSpinLock;

import org.springframework.stereotype.Component;

/** Redis SET NX 스핀 락으로 감싼 뒤 안에서 "락 없음" 로직을 실행한다 */
@Component
public class RedisSpinLockStockFacade implements StockDecreaser {

    private final RedisSpinLock spinLock;
    private final StockService stockService;

    public RedisSpinLockStockFacade(RedisSpinLock spinLock, StockService stockService) {
        this.spinLock = spinLock;
        this.stockService = stockService;
    }

    @Override
    public boolean decrease(long productId, int quantity) {
        return spinLock.executeWithLock("lock:stock:" + productId, () -> stockService.decrease(productId, quantity));
    }
}
