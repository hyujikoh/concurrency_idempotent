package hyujik.concurrent.infra.stock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비관적 락: SELECT ... FOR UPDATE로 행을 잠근 뒤 고친다.
 * 같은 행을 원하는 다른 트랜잭션은 이 트랜잭션이 끝날 때까지 DB에서 기다린다.
 */
@Service
public class PessimisticLockStockService implements StockDecreaser {

    private final StockRepository stockRepository;

    public PessimisticLockStockService(StockRepository stockRepository) {
        this.stockRepository = stockRepository;
    }

    @Override
    @Transactional
    public boolean decrease(long productId, int quantity) {
        Stock stock = stockRepository.findByIdForUpdate(productId).orElseThrow();
        return stock.decrease(quantity);
    }
}
