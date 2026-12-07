package hyujik.concurrent.infra.stock

import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 락 없음: 읽고(SELECT) → 메모리에서 계산하고 → 쓴다(UPDATE). 두 트랜잭션이 같은 값을 읽으면 갱신 손실이 생긴다.
 * 실패 기준선이면서, 바깥에서 락으로 감싸는 전략들(synchronized, 네임드 락, Redis 락)의 "안쪽 로직"으로도 쓰인다.
 */
@Service
class StockService(private val stockRepository: StockRepository) : StockDecreaser {

    @Transactional
    override fun decrease(productId: Long, quantity: Int): Boolean {
        val stock = stockRepository.findByIdOrNull(productId) ?: error("재고 없음: $productId")
        return stock.decrease(quantity)
    }
}
