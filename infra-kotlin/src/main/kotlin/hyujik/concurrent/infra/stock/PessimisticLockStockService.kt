package hyujik.concurrent.infra.stock

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 비관적 락: SELECT ... FOR UPDATE로 행을 잠근 뒤 고친다. 같은 행을 원하는 트랜잭션은 DB에서 기다린다. */
@Service
class PessimisticLockStockService(private val stockRepository: StockRepository) : StockDecreaser {

    @Transactional
    override fun decrease(productId: Long, quantity: Int): Boolean {
        val stock = stockRepository.findByIdForUpdate(productId) ?: error("재고 없음: $productId")
        return stock.decrease(quantity)
    }
}
