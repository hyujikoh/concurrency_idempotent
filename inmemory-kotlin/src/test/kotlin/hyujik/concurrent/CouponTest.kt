package hyujik.concurrent

import hyujik.concurrent.ConcurrencyTestHelper.executeConcurrently
import hyujik.concurrent.coupon.CouponManager
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** 시나리오 2. 선착순 쿠폰 발급 (실제로 검증되는 것은 Coupon의 AtomicInteger CAS) */
class CouponTest {

    @Test
    fun `쿠폰 수량보다 많이 요청해도 수량만큼만 발급된다`() {
        val manager = CouponManager()
        val successCount = AtomicInteger()

        executeConcurrently(150) {
            if (manager.issueCoupon("신규가입_10%")) successCount.incrementAndGet()
        }

        assertEquals(100, successCount.get())
        assertEquals(0, manager.getRemainingCount("신규가입_10%"))
        assertEquals(50, manager.getRemainingCount("생일_20%"))
    }
}
