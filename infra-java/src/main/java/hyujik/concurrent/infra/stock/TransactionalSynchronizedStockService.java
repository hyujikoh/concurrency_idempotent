package hyujik.concurrent.infra.stock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 흔한 실수: @Transactional 메서드에 synchronized를 붙인다.
 *
 * <p>트랜잭션 시작과 커밋은 Spring 프록시가 메서드 "바깥"에서 한다. 그래서 순서가
 * 트랜잭션 시작 → synchronized 진입 → 차감 → synchronized 해제 → (이 틈에 다음 스레드가 들어와 아직 커밋 안 된 옛 값을 읽음) → 커밋
 * 이 되어, 서버 1대에서도 갱신 손실이 생긴다.
 */
@Service
public class TransactionalSynchronizedStockService implements StockDecreaser {

    private final StockRepository stockRepository;

    public TransactionalSynchronizedStockService(StockRepository stockRepository) {
        this.stockRepository = stockRepository;
    }

    @Override
    @Transactional
    public synchronized boolean decrease(long productId, int quantity) {
        Stock stock = stockRepository.findById(productId).orElseThrow();
        return stock.decrease(quantity);
    }
}
