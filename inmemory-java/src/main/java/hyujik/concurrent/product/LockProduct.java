package hyujik.concurrent.product;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class LockProduct {
    private final Long id;
    private final String name;
    private int stock;
    private final ReentrantLock lock = new ReentrantLock(true); // 공정성 모드

    public LockProduct(Long id, String name, int initialStock) {
        this.id = id;
        this.name = name;
        this.stock = initialStock;
    }

    public boolean decreaseStock(int quantity) throws InterruptedException, TimeoutException {
        // 2초 타임아웃으로 락 획득 시도
        if (!lock.tryLock(2, TimeUnit.SECONDS)) {
            throw new TimeoutException("재고 처리 타임아웃");
        }

        try {
            if (stock >= quantity) {
                // 시뮬레이션
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                stock -= quantity;
                return true;
            }
            return false;
        } finally {
            lock.unlock(); // 반드시 해제
        }
    }

    // 읽기도 같은 락으로 보호해야 다른 스레드가 쓴 최신 값이 보인다 (가시성)
    public int getStock() {
        lock.lock();
        try {
            return stock;
        } finally {
            lock.unlock();
        }
    }
}