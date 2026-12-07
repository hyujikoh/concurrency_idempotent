package hyujik.concurrent.infra.stock

import org.springframework.stereotype.Component

/**
 * @Synchronized로 감싼 뒤, 안에서 트랜잭션을 시작하고 커밋까지 마친다.
 * 서버 1대에서는 정확하지만, 락(모니터)이 이 JVM의 이 객체에만 있으므로 서버가 2대가 되면 서로를 막지 못한다.
 */
@Component
class SynchronizedStockFacade(private val stockService: StockService) : StockDecreaser {

    @Synchronized
    override fun decrease(productId: Long, quantity: Int): Boolean =
        stockService.decrease(productId, quantity) // 트랜잭션은 이 호출 안에서 커밋된다
}
