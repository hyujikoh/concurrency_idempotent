package hyujik.concurrent.infra.stock

import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicLong
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 낙관적 락의 한 번 시도. 충돌하면 커밋 때 OptimisticLockingFailureException이 난다. */
@Service
class OptimisticLockStockService(private val versionedStockRepository: VersionedStockRepository) {

    @Transactional
    fun decrease(productId: Long, quantity: Int): Boolean {
        val stock = versionedStockRepository.findByIdOrNull(productId) ?: error("재고 없음: $productId")
        return stock.decrease(quantity) // 커밋 때 UPDATE ... WHERE product_id = ? AND version = ?
    }
}

/**
 * 낙관적 락 + 재시도. 충돌이 나면 잠깐 쉬었다가(1~10ms 무작위) 처음부터 다시 읽고 시도한다.
 * 재시도는 트랜잭션 바깥에서 해야 한다 (실패한 트랜잭션 안에서는 다시 시도할 수 없다).
 */
@Component
class OptimisticLockStockFacade(private val optimisticLockStockService: OptimisticLockStockService) : StockDecreaser {

    private val retries = AtomicLong()

    override fun decrease(productId: Long, quantity: Int): Boolean {
        while (true) {
            try {
                return optimisticLockStockService.decrease(productId, quantity)
            } catch (e: OptimisticLockingFailureException) {
                retries.incrementAndGet()
                Thread.sleep(ThreadLocalRandom.current().nextLong(1, 11))
            }
        }
    }

    fun retries(): Long = retries.get()

    fun resetRetries() = retries.set(0)
}
