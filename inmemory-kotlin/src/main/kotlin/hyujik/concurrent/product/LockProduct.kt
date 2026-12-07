package hyujik.concurrent.product

import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * ReentrantLock(공정성 모드) + tryLock 타임아웃.
 * Kotlin 표준 라이브러리의 withLock { }은 lock()/finally unlock()을 대신 써 준다.
 */
class LockProduct(val id: Long, val name: String, initialStock: Int) {

    private var currentStock: Int = initialStock
    private val lock = ReentrantLock(true) // 공정성 모드

    // 읽기도 같은 락으로 보호해야 다른 스레드가 쓴 최신 값이 보인다 (가시성)
    val stock: Int
        get() = lock.withLock { currentStock }

    fun decreaseStock(quantity: Int): Boolean {
        // 2초 타임아웃으로 락 획득 시도 (withLock에는 타임아웃이 없어 직접 tryLock)
        if (!lock.tryLock(2, TimeUnit.SECONDS)) {
            throw TimeoutException("재고 처리 타임아웃")
        }
        try {
            if (currentStock < quantity) return false
            Thread.sleep(1) // 시뮬레이션
            currentStock -= quantity
            return true
        } finally {
            lock.unlock() // 반드시 해제
        }
    }
}
