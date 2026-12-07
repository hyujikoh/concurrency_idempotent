package hyujik.concurrent.infra.stock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 락 없음: 읽고(SELECT) → 메모리에서 계산하고 → 쓴다(UPDATE).
 *
 * <p>두 트랜잭션이 같은 값을 읽으면 나중에 쓴 쪽이 먼저 쓴 쪽을 덮어쓴다 (갱신 손실).
 * 이 클래스는 실패 기준선이면서, 바깥에서 락으로 감싸는 전략들(synchronized, 네임드 락, Redis 락)의 "안쪽 로직"으로도 쓰인다.
 */
@Service
public class StockService implements StockDecreaser {

    private final StockRepository stockRepository;

    public StockService(StockRepository stockRepository) {
        this.stockRepository = stockRepository;
    }

    @Override
    @Transactional
    public boolean decrease(long productId, int quantity) {
        Stock stock = stockRepository.findById(productId).orElseThrow();
        return stock.decrease(quantity);
    }
}
