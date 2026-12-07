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

    // 동시성 제어 없음: 검사(stock >= quantity)와 차감(stock -= quantity) 사이에 다른 스레드가 끼어들 수 있다
    public boolean decreaseStockUnsafe(int quantity) {
        if (stock >= quantity) {
            // 시뮬레이션: 실제 처리 시간
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            stock -= quantity; // Race Condition 발생 지점 (읽기-계산-쓰기가 원자적이지 않음)
            return true;
        }
        return false;
    }

    public int getStock() {
        return stock;
    }
}

