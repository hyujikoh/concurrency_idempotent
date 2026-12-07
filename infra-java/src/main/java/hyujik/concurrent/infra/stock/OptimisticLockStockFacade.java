package hyujik.concurrent.infra.stock;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

/**
 * 낙관적 락 + 재시도. 충돌이 나면 잠깐 쉬었다가(1~10ms 무작위) 처음부터 다시 읽고 시도한다.
 * 충돌이 잦을수록 재시도가 늘어난다. 그 횟수를 {@link #retries()}로 센다.
 */
@Component
public class OptimisticLockStockFacade implements StockDecreaser {

    private final OptimisticLockStockService optimisticLockStockService;
    private final AtomicLong retries = new AtomicLong();

    public OptimisticLockStockFacade(OptimisticLockStockService optimisticLockStockService) {
        this.optimisticLockStockService = optimisticLockStockService;
    }

    @Override
    public boolean decrease(long productId, int quantity) {
        while (true) {
            try {
                return optimisticLockStockService.decrease(productId, quantity);
            } catch (OptimisticLockingFailureException e) {
                retries.incrementAndGet();
                backoff();
            }
        }
    }

    public long retries() {
        return retries.get();
    }

    public void resetRetries() {
        retries.set(0);
    }

    private static void backoff() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(1, 11));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("재시도 대기 중 인터럽트", e);
        }
    }
}
