package hyujik.concurrent

import hyujik.concurrent.product.MutexProduct
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 시나리오 4. 코루틴에서의 락 (Kotlin 전용)
 *
 * 코루틴은 스레드보다 가벼운 실행 단위라서, 스레드 기준으로 동작하는 락(synchronized, ReentrantLock)과
 * 코루틴 기준으로 동작하는 락(Mutex)의 차이가 드러난다.
 */
class CoroutineLockTest {

    @Test
    fun `코루틴은 스레드가 하나여도 suspend 지점에서 끼어들어 race condition이 생긴다`() = singleThread { dispatcher ->
        var stock = INITIAL_STOCK
        val successCount = AtomicInteger()

        withContext(dispatcher) {
            repeat(REQUEST_COUNT) {
                launch {
                    if (stock >= 1) {
                        delay(1) // 여기서 멈춘 사이 같은 스레드의 다른 코루틴이 재고를 확인한다
                        stock -= 1
                        successCount.incrementAndGet()
                    }
                }
            }
        }

        println("[코루틴, 스레드 1개, 보호 없음] 성공 ${successCount.get()}건, 남은 재고 $stock")
        assertTrue(successCount.get() > INITIAL_STOCK && stock < 0) {
            "초과 판매가 일어날 것으로 기대했지만 성공 ${successCount.get()}, 재고 $stock"
        }
    }

    @Test
    fun `Mutex로 여러 스레드의 코루틴 150개가 재고 100개를 정확히 차감한다`() = runBlocking {
        val product = MutexProduct(1L, "한정판 운동화", INITIAL_STOCK)
        val successCount = AtomicInteger()

        withContext(Dispatchers.Default) { // CPU 코어 수만큼의 스레드에서 실행
            repeat(REQUEST_COUNT) {
                launch { if (product.decreaseStock(1)) successCount.incrementAndGet() }
            }
        }

        assertEquals(INITIAL_STOCK, successCount.get())
        assertEquals(0, product.stock())
    }

    @Test
    fun `ReentrantLock은 같은 스레드에서 도는 코루틴들을 서로 막지 못한다`() = singleThread { dispatcher ->
        val threadLock = ReentrantLock()
        val mutex = Mutex()

        // 스레드 1개에서 코루틴 10개가 임계 구역에 들어가려 한다. 임계 구역 안에서 10ms 기다린다.
        val withThreadLock = maxConcurrentInside(dispatcher) { body ->
            threadLock.lock() // 락 주인이 "스레드"라서, 같은 스레드의 다른 코루틴은 재진입으로 통과한다
            try {
                body()
            } finally {
                threadLock.unlock()
            }
        }
        val withMutex = maxConcurrentInside(dispatcher) { body -> mutex.withLock { body() } }

        println("[임계 구역 동시 진입 최대 수] ReentrantLock $withThreadLock, Mutex $withMutex")
        assertEquals(10, withThreadLock, "ReentrantLock: 10개 모두 동시에 들어간다 (상호 배제 실패)")
        assertEquals(1, withMutex, "Mutex: 한 번에 하나만 들어간다")
    }

    @Test
    fun `임계 구역에서 기다리는 동안 synchronized는 스레드를 붙잡고 Mutex는 놓아준다`() {
        // 스레드 4개짜리 디스패처에서 락 경쟁 작업 20개(각 20ms)와 상관없는 작업 100개를 함께 돌린다.
        val monitor = Any()
        val mutex = Mutex()

        val blockingLatency = otherWorkLatencyMillis {
            synchronized(monitor) { Thread.sleep(20) } // synchronized 안에서는 suspend 함수를 부를 수 없다 (컴파일 오류)
        }
        val mutexLatency = otherWorkLatencyMillis {
            mutex.withLock { delay(20) } // 기다리는 코루틴은 멈추고 스레드는 다른 작업을 처리한다
        }

        println("[상관없는 작업 100개가 끝나기까지] synchronized ${blockingLatency}ms, Mutex ${mutexLatency}ms")
        assertTrue(mutexLatency * 5 < blockingLatency) {
            "Mutex 쪽이 훨씬 빨라야 한다: synchronized ${blockingLatency}ms, Mutex ${mutexLatency}ms"
        }
    }

    /** 코루틴 10개가 임계 구역(10ms 대기)에 들어갈 때, 동시에 안에 있었던 코루틴 수의 최댓값 */
    private suspend fun maxConcurrentInside(
        dispatcher: ExecutorCoroutineDispatcher,
        guard: suspend (body: suspend () -> Unit) -> Unit,
    ): Int {
        val inside = AtomicInteger()
        val maxInside = AtomicInteger()
        withContext(dispatcher) {
            repeat(10) {
                launch {
                    guard {
                        maxInside.accumulateAndGet(inside.incrementAndGet()) { a, b -> maxOf(a, b) }
                        delay(10)
                        inside.decrementAndGet()
                    }
                }
            }
        }
        return maxInside.get()
    }

    /** 락 경쟁 작업 20개를 먼저 띄운 뒤, 상관없는 작업 100개(각 1ms 대기)가 모두 끝나기까지 걸린 시간 */
    private fun otherWorkLatencyMillis(criticalSection: suspend () -> Unit): Long =
        Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { dispatcher ->
            runBlocking(dispatcher) {
                repeat(20) { launch { criticalSection() } }

                val start = System.nanoTime()
                val finishedAt = List(100) { async { delay(1); System.nanoTime() } }.awaitAll()
                (finishedAt.max() - start) / 1_000_000
            }
        }

    private fun singleThread(block: suspend (ExecutorCoroutineDispatcher) -> Unit) =
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            runBlocking { block(dispatcher) }
        }

    private companion object {
        const val INITIAL_STOCK = 100
        const val REQUEST_COUNT = 150
    }
}
