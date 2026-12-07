package hyujik.concurrent.product;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class SynchronizedProduct {
    private final Long id;
    private final String name;
    private int stock;

    public SynchronizedProduct(Long id, String name, int initialStock) {
        this.id = id;
        this.name = name;
        this.stock = initialStock;
    }

    // synchronized로 보호
    public synchronized boolean decreaseStock(int quantity) {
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
        return false; // 재고 부족
    }

    // 읽기도 같은 모니터로 보호해야 다른 스레드가 쓴 최신 값이 보인다 (가시성)
    public synchronized int getStock() {
        return stock;
    }
}
