package hyujik.concurrent.product;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class AtomicProduct {
    private final Long id;
    private final String name;
    private final AtomicInteger stock;

    public AtomicProduct(Long id, String name, int initialStock) {
        this.id = id;
        this.name = name;
        this.stock = new AtomicInteger(initialStock);
    }

    public boolean decreaseStock(int quantity) {
        while (true) {
            int currentStock = stock.get();

            if (currentStock < quantity) {
                return false; // 재고 부족
            }

            // CAS: 현재값이 currentStock이면 (currentStock - quantity)로 업데이트
            if (stock.compareAndSet(currentStock, currentStock - quantity)) {
                return true; // 성공
            }
            // 실패하면 루프 반복 (다시 시도)
        }
    }

    public int getStock() {
        return stock.get();
    }
}