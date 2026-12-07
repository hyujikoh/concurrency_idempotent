package hyujik.concurrent.infra.stock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 낙관적 락의 한 번 시도. 충돌하면 커밋 때 OptimisticLockingFailureException이 난다.
 * 재시도는 트랜잭션 바깥({@link OptimisticLockStockFacade})에서 한다. (실패한 트랜잭션 안에서는 다시 시도할 수 없다)
 */
@Service
public class OptimisticLockStockService {

    private final VersionedStockRepository versionedStockRepository;

    public OptimisticLockStockService(VersionedStockRepository versionedStockRepository) {
        this.versionedStockRepository = versionedStockRepository;
    }

    @Transactional
    public boolean decrease(long productId, int quantity) {
        VersionedStock stock = versionedStockRepository.findById(productId).orElseThrow();
        return stock.decrease(quantity); // 커밋 때 UPDATE ... WHERE product_id = ? AND version = ?
    }
}
