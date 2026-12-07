package hyujik.concurrent.infra.stock

import hyujik.concurrent.infra.lock.MysqlNamedLock
import hyujik.concurrent.infra.lock.RedisSpinLock
import java.util.concurrent.TimeUnit
import org.redisson.api.RedissonClient
import org.springframework.stereotype.Component

/*
 * 바깥에서 분산 락을 잡고, 안에서 "락 없음" 로직(StockService)을 실행하는 전략들.
 * 모두 트랜잭션이 커밋된 뒤에 락을 푼다는 점이 중요하다 (@Transactional + @Synchronized 실수와 반대).
 */

/** MySQL 네임드 락(GET_LOCK) */
@Component
class NamedLockStockFacade(
    private val namedLock: MysqlNamedLock,
    private val stockService: StockService,
) : StockDecreaser {

    override fun decrease(productId: Long, quantity: Int): Boolean =
        namedLock.executeWithLock("stock:$productId") { stockService.decrease(productId, quantity) }
}

/** Redis SET NX 스핀 락 */
@Component
class RedisSpinLockStockFacade(
    private val spinLock: RedisSpinLock,
    private val stockService: StockService,
) : StockDecreaser {

    override fun decrease(productId: Long, quantity: Int): Boolean =
        spinLock.executeWithLock("lock:stock:$productId") { stockService.decrease(productId, quantity) }
}

/**
 * Redisson 분산 락. 락이 풀리면 Redis pub/sub으로 기다리는 쪽에 알려 주므로 스핀 락처럼 계속 묻지 않는다.
 * 점유 시간을 주지 않으면 watchdog이 락을 잡은 동안 만료 시간을 자동으로 늘려 준다.
 */
@Component
class RedissonLockStockFacade(
    private val redissonClient: RedissonClient,
    private val stockService: StockService,
) : StockDecreaser {

    override fun decrease(productId: Long, quantity: Int): Boolean {
        val lock = redissonClient.getLock("lock:stock:$productId")
        check(lock.tryLock(WAIT_SECONDS, TimeUnit.SECONDS)) { "락 획득 대기 시간 초과: $productId" }
        try {
            return stockService.decrease(productId, quantity) // 커밋까지 끝난 뒤 락을 푼다
        } finally {
            lock.unlock()
        }
    }

    private companion object {
        const val WAIT_SECONDS = 30L
    }
}
