package hyujik.concurrent.infra.stock

import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 흔한 실수: @Transactional 메서드에 @Synchronized를 붙인다.
 * 트랜잭션 커밋은 Spring 프록시가 메서드 "바깥"에서 하므로, 락이 풀린 뒤 커밋되기 전 틈에 다음 스레드가 옛 값을 읽는다.
 */
@Service
class TransactionalSynchronizedStockService(private val stockRepository: StockRepository) : StockDecreaser {

    @Transactional
    @Synchronized
    override fun decrease(productId: Long, quantity: Int): Boolean {
        val stock = stockRepository.findByIdOrNull(productId) ?: error("재고 없음: $productId")
        return stock.decrease(quantity)
    }
}
