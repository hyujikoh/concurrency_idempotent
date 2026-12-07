package hyujik.concurrent

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 여러 스레드를 같은 출발선에 세운 뒤 한 번에 출발시키고, 모두 끝날 때까지 기다립니다.
 *
 * - 작업 안에서 던져진 예외는 모아 두었다가 테스트 스레드에서 다시 던집니다.
 * - 정해진 시간 안에 끝나지 않으면 실패시킵니다.
 */
object ConcurrencyTestHelper {

    private const val TIMEOUT_SECONDS = 30L

    /** 작업은 자기 스레드 번호(0부터 threadCount - 1)를 받습니다. 필요 없으면 무시하면 됩니다. */
    fun executeConcurrently(threadCount: Int, task: (index: Int) -> Unit) {
        val readyLatch = CountDownLatch(threadCount) // 모든 스레드의 준비 상태를 추적
        val startLatch = CountDownLatch(1)           // 모든 스레드의 동시 시작을 제어
        val doneLatch = CountDownLatch(threadCount)  // 모든 스레드의 작업 완료를 추적
        val errors = ConcurrentLinkedQueue<Throwable>()

        val executor = Executors.newFixedThreadPool(threadCount)
        try {
            repeat(threadCount) { index ->
                executor.execute {
                    try {
                        readyLatch.countDown()
                        startLatch.await()
                        task(index)
                    } catch (e: Throwable) {
                        errors += e // 예외를 삼키지 않고 기록
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }

            readyLatch.awaitOrFail("모든 스레드가 준비되지 못했습니다.")
            startLatch.countDown()
            doneLatch.awaitOrFail("끝나지 않은 작업이 있습니다. 교착 상태를 의심하세요.")
        } finally {
            executor.shutdownNow()
        }

        if (errors.isNotEmpty()) {
            throw AssertionError("작업 ${threadCount}개 중 ${errors.size}개가 예외를 던졌습니다.", errors.peek()).apply {
                errors.drop(1).take(5).forEach(::addSuppressed)
            }
        }
    }

    private fun CountDownLatch.awaitOrFail(message: String) {
        if (!await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            throw AssertionError("${TIMEOUT_SECONDS}초 안에 끝나지 않았습니다: $message")
        }
    }
}
