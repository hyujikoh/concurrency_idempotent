package hyujik.concurrent.infra.stock;

import hyujik.concurrent.infra.lock.MysqlNamedLock;

import org.springframework.stereotype.Component;

/**
 * MySQL 네임드 락으로 감싼 뒤 안에서 "락 없음" 로직을 실행한다.
 * 락을 푸는 시점이 트랜잭션 커밋 뒤라는 점이 중요하다 (@Transactional + synchronized 실수와 반대).
 */
@Component
public class NamedLockStockFacade implements StockDecreaser {

    private final MysqlNamedLock namedLock;
    private final StockService stockService;

    public NamedLockStockFacade(MysqlNamedLock namedLock, StockService stockService) {
        this.namedLock = namedLock;
        this.stockService = stockService;
    }

    @Override
    public boolean decrease(long productId, int quantity) {
        return namedLock.executeWithLock("stock:" + productId, () -> stockService.decrease(productId, quantity));
    }
}
