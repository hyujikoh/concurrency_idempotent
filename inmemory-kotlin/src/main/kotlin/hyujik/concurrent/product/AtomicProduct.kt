package hyujik.concurrent.product

import java.util.concurrent.atomic.AtomicInteger

/**
 * AtomicInteger의 compareAndSet(CAS) 재시도 루프. 락 없이 값 하나를 원자적으로 바꾼다.
 */
class AtomicProduct(val id: Long, val name: String, initialStock: Int) {

    private val currentStock = AtomicInteger(initialStock)

    val stock: Int
        get() = currentStock.get()

    fun decreaseStock(quantity: Int): Boolean {
        while (true) {
            val current = currentStock.get()
            if (current < quantity) return false // 재고 부족

            // CAS: 현재값이 current이면 (current - quantity)로 업데이트, 아니면 다시 시도
            if (currentStock.compareAndSet(current, current - quantity)) return true
        }
    }
}
