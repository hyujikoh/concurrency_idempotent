package hyujik.concurrent.service

import hyujik.concurrent.payment.Payment
import hyujik.concurrent.payment.PaymentGateway
import hyujik.concurrent.payment.PaymentRepository
import hyujik.concurrent.payment.PaymentRequest
import hyujik.concurrent.payment.PaymentResponse
import java.util.concurrent.ConcurrentHashMap

/**
 * Kotlin에서 자주 하는 실수: ConcurrentHashMap에 getOrPut을 쓰는 것.
 *
 * Kotlin 표준 라이브러리의 ConcurrentMap.getOrPut은 "맵에 값은 한 번만 들어가지만,
 * 값을 만드는 람다는 여러 번 실행될 수 있다"고 문서에 적혀 있다.
 * 람다 안에 결제 같은 부수 효과가 있으면, 호출자는 모두 같은 응답을 받는데도 실제 결제는 여러 번 일어난다.
 * 부수 효과가 있으면 computeIfAbsent를 써야 한다. (AtomicPaymentService 참고)
 */
class GetOrPutPaymentService(private val paymentRepository: PaymentRepository) {

    private val processedRequests = ConcurrentHashMap<String, PaymentResponse>()

    fun pay(request: PaymentRequest, idempotencyKey: String): PaymentResponse =
        processedRequests.getOrPut(idempotencyKey) {
            PaymentGateway.approve() // 외부 PG 승인 (1ms)
            val payment = paymentRepository.save(Payment.create(request.amount, request.userId))
            PaymentResponse.from(payment)
        }
}
