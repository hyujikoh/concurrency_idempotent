package hyujik.concurrent.service

import hyujik.concurrent.payment.Payment
import hyujik.concurrent.payment.PaymentGateway
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse
import java.util.concurrent.ConcurrentHashMap

/** 보호 장치 없음: 확인(containsKey)과 저장(put)이 따로 일어나 동시 요청에 안전하지 않다 (check-then-act) */
class PaymentService(private val paymentRepository: PaymentRepository) {

    private val processedRequests = ConcurrentHashMap<String, PaymentResponse>()

    fun pay(request: PaymentRequest, idempotencyKey: String): PaymentResponse {
        // 1. 이미 처리된 요청인지 확인
        processedRequests[idempotencyKey]?.let { return it }

        // 2. 신규 요청 처리
        PaymentGateway.approve() // 외부 PG 승인 (1ms)
        val payment = paymentRepository.save(Payment.create(request.amount, request.userId))

        // 3. 응답 생성 및 캐싱
        return PaymentResponse.from(payment).also { processedRequests[idempotencyKey] = it }
    }
}
