package hyujik.concurrent.product

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 코루틴용 락인 Mutex로 보호하는 재고.
 *
 * - synchronized / ReentrantLock은 "스레드"가 락을 소유하고, 기다리는 동안 스레드를 붙잡는다.
 * - Mutex는 "코루틴"이 락을 소유하고, 기다리는 동안 코루틴만 멈추고(suspend) 스레드는 다른 일을 한다.
 * - 그래서 임계 구역 안에서 delay 같은 suspend 함수를 부를 수 있다.
 */
class MutexProduct(val id: Long, val name: String, initialStock: Int) {

    private val mutex = Mutex()
    private var currentStock: Int = initialStock

    suspend fun stock(): Int = mutex.withLock { currentStock }

    suspend fun decreaseStock(quantity: Int): Boolean = mutex.withLock {
        if (currentStock < quantity) return@withLock false // 재고 부족
        delay(1) // I/O 대기 흉내: 스레드를 막지 않고 코루틴만 멈춘다
        currentStock -= quantity
        true
    }
}
