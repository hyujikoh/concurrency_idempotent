package hyujik.concurrent.infra.support

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 요청 N개를 같은 출발선에서 동시에 보내고, 모두 끝날 때까지 걸린 시간을 잰다.
 * (inmemory 모듈의 ConcurrencyTestHelper와 같은 방식에 시간 측정을 더했다)
 */
object ConcurrentRunner {

    private const val TIMEOUT_SECONDS = 120L

    /** 출발 신호부터 마지막 요청이 끝날 때까지 걸린 시간(ms)을 돌려준다 */
    fun run(requestCount: Int, task: (index: Int) -> Unit): Long {
        val readyLatch = CountDownLatch(requestCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(requestCount)
        val errors = ConcurrentLinkedQueue<Throwable>()

        val executor = Executors.newFixedThreadPool(requestCount)
        val elapsedMillis = try {
            repeat(requestCount) { index ->
                executor.execute {
                    try {
                        readyLatch.countDown()
                        startLatch.await()
                        task(index)
                    } catch (e: Throwable) {
                        errors += e
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }

            readyLatch.await()
            val start = System.nanoTime()
            startLatch.countDown()
            if (!doneLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw AssertionError("${TIMEOUT_SECONDS}초 안에 끝나지 않은 요청이 있습니다.")
            }
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        } finally {
            executor.shutdownNow()
        }

        if (errors.isNotEmpty()) {
            throw AssertionError("요청 ${requestCount}개 중 ${errors.size}개가 예외를 던졌습니다.", errors.peek()).apply {
                errors.drop(1).take(5).forEach(::addSuppressed)
            }
        }
        return elapsedMillis
    }
}
