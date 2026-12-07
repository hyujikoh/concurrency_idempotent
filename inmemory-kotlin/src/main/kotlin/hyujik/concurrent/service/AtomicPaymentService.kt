package hyujik.concurrent.service

import hyujik.concurrent.payment.Payment
import hyujik.concurrent.payment.PaymentGateway
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** ConcurrentHashMap.computeIfAbsent: 같은 키에 대해 "확인 + 생성 + 저장"이 원자적으로 한 번만 실행된다 */
class AtomicPaymentService(private val paymentRepository: PaymentRepository) {

    private val processedRequests = ConcurrentHashMap<String, PaymentResponse>()
    private val paymentCount = AtomicInteger(0) // 처리된 결제 카운트 (원자적 연산)

    val processedCount: Int
        get() = paymentCount.get()

    fun pay(request: PaymentRequest, idempotencyKey: String): PaymentResponse =
        processedRequests.computeIfAbsent(idempotencyKey) {
            PaymentGateway.approve() // 외부 PG 승인 (1ms)
            val payment = paymentRepository.save(Payment.create(request.amount, request.userId))
            paymentCount.incrementAndGet()
            PaymentResponse.from(payment)
        }
}
