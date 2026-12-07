package hyujik.concurrent.service

import hyujik.concurrent.payment.Payment
import hyujik.concurrent.payment.PaymentGateway
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse
import java.util.concurrent.ConcurrentHashMap

/** ConcurrentHashMap.compute: 키 단위로 잠그므로 키가 다르면 병렬로 처리된다 */
class ConcurrentHashMapPaymentService(private val paymentRepository: PaymentRepository) {

    private val processedRequests = ConcurrentHashMap<String, PaymentResponse>()

    fun pay(request: PaymentRequest, idempotencyKey: String): PaymentResponse =
        processedRequests.compute(idempotencyKey) { _, existing ->
            // 이미 처리된 요청
            existing ?: run {
                // 신규 요청 처리
                PaymentGateway.approve() // 외부 PG 승인 (1ms)
                val payment = paymentRepository.save(Payment.create(request.amount, request.userId))
                PaymentResponse.from(payment)
            }
        }!!
}
