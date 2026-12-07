package hyujik.concurrent.infra.stock

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 조건부 UPDATE: `UPDATE stock SET quantity = quantity - ? WHERE product_id = ? AND quantity >= ?`
 * 확인과 차감이 SQL 한 문장이라 DB가 원자적으로 처리한다. 애플리케이션에서 값을 읽지 않으므로 갱신 손실이 없다.
 */
@Service
class ConditionalUpdateStockService(private val stockRepository: StockRepository) : StockDecreaser {

    @Transactional
    override fun decrease(productId: Long, quantity: Int): Boolean =
        stockRepository.decreaseIfEnough(productId, quantity) == 1
}
