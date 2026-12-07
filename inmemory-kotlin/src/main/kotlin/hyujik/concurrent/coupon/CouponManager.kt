package hyujik.concurrent.coupon

import java.util.concurrent.ConcurrentHashMap

class CouponManager {

    // 여러 쿠폰 등록 (생성 후에는 읽기만 한다)
    private val coupons = ConcurrentHashMap(
        listOf(
            Coupon("신규가입_10%", 100),
            Coupon("생일_20%", 50),
            Coupon("추천_5%", 200),
        ).associateBy { it.name },
    )

    fun issueCoupon(couponName: String): Boolean = coupons[couponName]?.issue() ?: false

    fun getRemainingCount(couponName: String): Int = coupons[couponName]?.remainingCount ?: -1
}
