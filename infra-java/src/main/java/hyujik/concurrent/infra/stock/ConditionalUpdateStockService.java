package hyujik.concurrent.infra.stock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 조건부 UPDATE: {@code UPDATE stock SET quantity = quantity - ? WHERE product_id = ? AND quantity >= ?}
 *
 * <p>확인과 차감이 SQL 한 문장이라 DB가 행 잠금으로 원자적으로 처리한다. 애플리케이션에서 값을 읽지 않으므로 갱신 손실이 없다.
 */
@Service
public class ConditionalUpdateStockService implements StockDecreaser {

    private final StockRepository stockRepository;

    public ConditionalUpdateStockService(StockRepository stockRepository) {
        this.stockRepository = stockRepository;
    }

    @Override
    @Transactional
    public boolean decrease(long productId, int quantity) {
        return stockRepository.decreaseIfEnough(productId, quantity) == 1;
    }
}
