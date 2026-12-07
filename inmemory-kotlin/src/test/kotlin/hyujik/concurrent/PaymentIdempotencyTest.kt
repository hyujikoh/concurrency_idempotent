package hyujik.concurrent

import hyujik.concurrent.ConcurrencyTestHelper.executeConcurrently
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse
import hyujik.concurrent.service.AsyncPaymentService
import hyujik.concurrent.service.AtomicPaymentService
import hyujik.concurrent.service.ConcurrentHashMapPaymentService
import hyujik.concurrent.service.GetOrPutPaymentService
import hyujik.concurrent.service.LockPaymentService
import hyujik.concurrent.service.PaymentService
import hyujik.concurrent.service.SynchronizedPaymentService
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 시나리오 3. 결제 멱등성 (Java 버전 PaymentIdempotencyTest와 같은 조건)
 *
 * 같은 멱등성 키로 결제 요청이 여러 번 들어와도 결제는 한 번만 일어나야 하고,
 * 모든 호출자는 같은 결제 결과(paymentId)를 받아야 한다.
 */
class PaymentIdempotencyTest {

    @Test
    fun `동일한 멱등성 키로 2번 순차 요청하면 1번만 처리`() {
        val repository = PaymentRepository()
        val service = PaymentService(repository)
        val request = PaymentRequest(10000, "user_123")

        val response1 = service.pay(request, "payment_001")
        val response2 = service.pay(request, "payment_001")

        assertEquals(1, repository.countByUserId("user_123"))
        assertEquals(response1.paymentId, response2.paymentId)
    }

    @Test
    fun `보호 장치가 없으면 같은 키로 동시에 요청할 때 결제가 여러 번 일어난다`() {
        val repository = PaymentRepository()
        val service = PaymentService(repository)
        val request = PaymentRequest(10000, "user_unsafe")

        executeConcurrently(REQUEST_COUNT) { service.pay(request, "unsafe_pay_001") }

        val paymentCount = repository.countByUserId("user_unsafe")
        println("[보호 없음] 같은 키 ${REQUEST_COUNT}건 동시 요청 → 결제 ${paymentCount}건")
        assertTrue(paymentCount > 1) { "중복 결제가 발생할 것으로 기대했지만 ${paymentCount}건" }
    }

    @Test
    fun `getOrPut은 응답은 하나로 모아도 결제는 여러 번 일어난다`() {
        val repository = PaymentRepository()
        val service = GetOrPutPaymentService(repository)
        val request = PaymentRequest(10000, "user_getorput")
        val responses = ConcurrentLinkedQueue<PaymentResponse>()

        executeConcurrently(REQUEST_COUNT) { responses += service.pay(request, "getorput_pay_001") }

        val paymentCount = repository.countByUserId("user_getorput")
        val distinctIds = responses.map { it.paymentId }.toSet()
        println("[getOrPut] 호출자가 받은 paymentId ${distinctIds.size}종류, 실제 결제 ${paymentCount}건")

        // 호출자 쪽에서 보면 멀쩡해 보인다 (모두 같은 paymentId)
        assertEquals(1, distinctIds.size)
        // 하지만 실제 결제는 여러 번 일어났다 (람다가 여러 번 실행됨)
        assertTrue(paymentCount > 1) { "중복 결제가 발생할 것으로 기대했지만 ${paymentCount}건" }
    }

    @Test
    fun `@Synchronized - 같은 키 동시 요청 100건이면 결제 1건, 모두 같은 응답`() {
        val repository = PaymentRepository()
        val service = SynchronizedPaymentService(repository)
        val request = PaymentRequest(5000, "user_sync")
        val responses = ConcurrentLinkedQueue<PaymentResponse>()

        executeConcurrently(REQUEST_COUNT) { responses += service.pay(request, "pay_001") }

        assertPaidOnce(repository, "user_sync", responses)
    }

    @Test
    fun `ReentrantLock - 같은 키 동시 요청 100건이면 결제 1건, 모두 같은 응답`() {
        val repository = PaymentRepository()
        val service = LockPaymentService(repository)
        val request = PaymentRequest(15000, "user_lock")
        val responses = ConcurrentLinkedQueue<PaymentResponse>()

        executeConcurrently(REQUEST_COUNT) { responses += service.pay(request, "lock_pay_001") }

        assertPaidOnce(repository, "user_lock", responses)
    }

    @Test
    fun `BlockingQueue와 워커 5개 - 같은 키 동시 요청 100건이면 결제 1건, 모두 같은 응답`() {
        val repository = PaymentRepository()
        val service = AsyncPaymentService(repository)
        val request = PaymentRequest(20000, "user_async")
        val futures = ConcurrentLinkedQueue<CompletableFuture<PaymentResponse>>()

        try {
            executeConcurrently(REQUEST_COUNT) { futures += service.pay(request, "async_pay_001") }

            val responses = futures.mapTo(ConcurrentLinkedQueue()) { it.get(5, TimeUnit.SECONDS) }
            assertPaidOnce(repository, "user_async", responses)
        } finally {
            service.shutdown() // 실패해도 워커 스레드를 정리
        }
    }

    @Test
    fun `computeIfAbsent - 같은 키 동시 요청 100건이면 결제 1건, 모두 같은 응답`() {
        val repository = PaymentRepository()
        val service = AtomicPaymentService(repository)
        val request = PaymentRequest(12000, "user_atomic")
        val responses = ConcurrentLinkedQueue<PaymentResponse>()

        executeConcurrently(REQUEST_COUNT) { responses += service.pay(request, "atomic_pay_001") }

        assertPaidOnce(repository, "user_atomic", responses)
        assertEquals(1, service.processedCount)
    }

    @Test
    fun `compute - 키 3개에 동시 요청 90건이면 키마다 결제 1건`() {
        val repository = PaymentRepository()
        val service = ConcurrentHashMapPaymentService(repository)
        val keys = listOf("pay_1", "pay_2", "pay_3")

        // 스레드 번호로 키를 고르게 나눈다 (키마다 정확히 30건)
        executeConcurrently(90) { index ->
            val key = keys[index % keys.size]
            service.pay(PaymentRequest(5000, "user_$key"), key)
        }

        keys.forEach { key -> assertEquals(1, repository.countByUserId("user_$key"), "$key 결제 건수") }
    }

    private fun assertPaidOnce(repository: PaymentRepository, userId: String, responses: Collection<PaymentResponse>) {
        assertEquals(REQUEST_COUNT, responses.size, "모든 요청이 응답을 받아야 한다")
        assertEquals(1, repository.countByUserId(userId), "결제는 1건이어야 한다")
        assertEquals(1, responses.map { it.paymentId }.toSet().size, "모든 호출자가 같은 paymentId를 받아야 한다")
    }

    private companion object {
        const val REQUEST_COUNT = 100
    }
}
