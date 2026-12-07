package hyujik.concurrent.coupon

import java.util.concurrent.atomic.AtomicInteger

class Coupon(val name: String, initialCount: Int) {

    private val remaining = AtomicInteger(initialCount)

    val remainingCount: Int
        get() = remaining.get()

    fun issue(): Boolean {
        while (true) {
            val current = remaining.get()
            if (current <= 0) return false // 쿠폰 소진
            if (remaining.compareAndSet(current, current - 1)) return true
        }
    }
}
