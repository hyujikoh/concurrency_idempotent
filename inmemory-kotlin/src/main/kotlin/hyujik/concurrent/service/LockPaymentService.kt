package hyujik.concurrent.service

import hyujik.concurrent.payment.Payment
import hyujik.concurrent.payment.PaymentGateway
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock

/** ReentrantLock 하나로 전체 보호 + 2초 대기 타임아웃 */
class LockPaymentService(private val paymentRepository: PaymentRepository) {

    private val processedRequests = HashMap<String, PaymentResponse>()
    private val lock = ReentrantLock(true) // 공정성 모드

    fun pay(request: PaymentRequest, idempotencyKey: String): PaymentResponse {
        if (!lock.tryLock(2, TimeUnit.SECONDS)) {
            throw TimeoutException("결제 처리 대기 시간 초과")
        }
        try {
            processedRequests[idempotencyKey]?.let { return it }

            PaymentGateway.approve() // 외부 PG 승인 (1ms)
            val payment = paymentRepository.save(Payment.create(request.amount, request.userId))

            return PaymentResponse.from(payment).also { processedRequests[idempotencyKey] = it }
        } finally {
            lock.unlock() // 반드시 해제
        }
    }
}
