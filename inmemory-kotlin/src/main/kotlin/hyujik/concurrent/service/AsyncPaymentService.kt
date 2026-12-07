package hyujik.concurrent.service

import hyujik.concurrent.payment.Payment
import hyujik.concurrent.payment.PaymentGateway
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse
import hyujik.concurrent.payment.PaymentTask
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** BlockingQueue에 요청을 쌓고 워커 5개가 꺼내 처리한다 */
class AsyncPaymentService(private val paymentRepository: PaymentRepository) {

    private val paymentQueue = LinkedBlockingQueue<PaymentTask>(100)
    private val executor = Executors.newFixedThreadPool(WORKER_COUNT)
    private val processedRequests = ConcurrentHashMap<String, PaymentResponse>()

    init {
        // 백그라운드 처리 시작
        repeat(WORKER_COUNT) { executor.submit(::processPayments) }
    }

    // 클라이언트 요청 (빠르게 반환)
    fun pay(request: PaymentRequest, idempotencyKey: String): CompletableFuture<PaymentResponse> {
        // 이미 처리된 요청이면 즉시 반환
        processedRequests[idempotencyKey]?.let { return CompletableFuture.completedFuture(it) }

        // 큐에 넣고 즉시 반환
        val task = PaymentTask(request, idempotencyKey)
        paymentQueue.put(task)
        return task.future
    }

    // 백그라운드 처리
    private fun processPayments() {
        while (!Thread.currentThread().isInterrupted) {
            try {
                process(paymentQueue.take())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun process(task: PaymentTask) {
        try {
            // 워커 여러 개가 같은 키를 동시에 처리해도 computeIfAbsent가 키 단위로 한 번만 결제한다
            val response = processedRequests.computeIfAbsent(task.idempotencyKey) {
                PaymentGateway.approve() // 외부 PG 승인 (1ms)
                val payment = paymentRepository.save(Payment.create(task.request.amount, task.request.userId))
                PaymentResponse.from(payment)
            }
            task.future.complete(response)
        } catch (e: RuntimeException) {
            task.future.completeExceptionally(e) // 실패해도 호출자가 무한정 기다리지 않게
        }
    }

    fun shutdown() {
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }

    private companion object {
        const val WORKER_COUNT = 5
    }
}
