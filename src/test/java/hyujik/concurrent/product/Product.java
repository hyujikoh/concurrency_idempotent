package hyujik.concurrent.product;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class Product {
    private final Long id;
    private final String name;
    private int stock;

    public Product(Long id, String name, int initialStock) {
        this.id = id;
        this.name = name;
        this.stock = initialStock;
    }

    // 동시성 제어 없음
    public void decreaseStockUnsafe(int quantity) {
        if (stock >= quantity) {
            // 시뮬레이션: 실제 처리 시간
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            stock -= quantity; // Race Condition 발생 지점
        }
    }

    public int getStock() {
        return stock;
    }
}

