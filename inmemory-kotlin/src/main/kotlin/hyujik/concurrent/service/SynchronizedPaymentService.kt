package hyujik.concurrent.service

import hyujik.concurrent.payment.Payment
import hyujik.concurrent.payment.PaymentGateway
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse

/** @Synchronized로 메서드 전체 보호. 키가 달라도 모든 요청이 한 줄로 선다. */
class SynchronizedPaymentService(private val paymentRepository: PaymentRepository) {

    private val processedRequests = HashMap<String, PaymentResponse>()

    @Synchronized
    fun pay(request: PaymentRequest, idempotencyKey: String): PaymentResponse {
        processedRequests[idempotencyKey]?.let { return it }

        PaymentGateway.approve() // 외부 PG 승인 (1ms)
        val payment = paymentRepository.save(Payment.create(request.amount, request.userId))

        return PaymentResponse.from(payment).also { processedRequests[idempotencyKey] = it }
    }
}
