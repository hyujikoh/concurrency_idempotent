package hyujik.concurrent.payment

import java.util.concurrent.ConcurrentHashMap

/** 메모리 기반 저장소 (실무에서는 실제 DB) */
class PaymentRepository {

    private val storage = ConcurrentHashMap<Long, Payment>()

    fun save(payment: Payment): Payment {
        storage[payment.id] = payment
        return payment
    }

    fun findById(id: Long): Payment? = storage[id]

    fun countByUserId(userId: String): Int = storage.values.count { it.userId == userId }
}
