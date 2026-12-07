package hyujik.concurrent

import hyujik.concurrent.ConcurrencyTestHelper.executeConcurrently
import hyujik.concurrent.product.AtomicProduct
import hyujik.concurrent.product.LockProduct
import hyujik.concurrent.product.Product
import hyujik.concurrent.product.SynchronizedProduct
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * 시나리오 1. 한정판 재고 차감 (Java 버전 StockTest와 같은 조건)
 *
 * 재고(100)보다 많은 요청(150)을 동시에 보낸다.
 * 정합성 기준: 남은 재고 >= 0 이고 성공 수 + 남은 재고 == 초기 재고
 */
class StockTest {

    @Test
    fun `동시성 제어가 없으면 재고보다 많이 팔리거나 차감이 사라진다`() {
        val product = Product(1L, "한정판 운동화", INITIAL_STOCK)
        val successCount = AtomicInteger()

        executeConcurrently(REQUEST_COUNT) {
            if (product.decreaseStockUnsafe(1)) successCount.incrementAndGet()
        }

        println("[동시성 제어 없음] 성공 ${successCount.get()}건, 남은 재고 ${product.stock}")
        assertFalse(isConsistent(successCount.get(), product.stock)) {
            "정합성이 깨질 것으로 기대했지만 유지됨: 성공 ${successCount.get()}, 재고 ${product.stock}"
        }
    }

    @Test
    fun `@Synchronized로 재고를 정확히 관리`() {
        val product = SynchronizedProduct(1L, "한정판 운동화", INITIAL_STOCK)
        val successCount = AtomicInteger()

        executeConcurrently(REQUEST_COUNT) {
            if (product.decreaseStock(1)) successCount.incrementAndGet()
        }

        assertSoldOutExactly(successCount.get(), product.stock)
    }

    @Test
    fun `ReentrantLock으로 재고를 정확히 관리`() {
        val product = LockProduct(1L, "한정판 운동화", INITIAL_STOCK)
        val successCount = AtomicInteger()

        executeConcurrently(REQUEST_COUNT) {
            if (product.decreaseStock(1)) successCount.incrementAndGet()
        }

        assertSoldOutExactly(successCount.get(), product.stock)
    }

    @Test
    fun `AtomicInteger CAS로 재고를 정확히 관리`() {
        val product = AtomicProduct(1L, "한정판 운동화", INITIAL_STOCK)
        val successCount = AtomicInteger()

        executeConcurrently(REQUEST_COUNT) {
            if (product.decreaseStock(1)) successCount.incrementAndGet()
        }

        assertSoldOutExactly(successCount.get(), product.stock)
    }

    private fun isConsistent(successCount: Int, remainingStock: Int) =
        remainingStock >= 0 && successCount <= INITIAL_STOCK && successCount + remainingStock == INITIAL_STOCK

    private fun assertSoldOutExactly(successCount: Int, remainingStock: Int) {
        assertEquals(INITIAL_STOCK, successCount, "성공 건수는 초기 재고와 같아야 한다")
        assertEquals(0, remainingStock, "남은 재고는 0이어야 한다")
    }

    private companion object {
        const val INITIAL_STOCK = 100
        const val REQUEST_COUNT = 150
    }
}
