package hyujik.concurrent.coupon;

import java.util.concurrent.ConcurrentHashMap;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class CouponManager {
    private final ConcurrentHashMap<String, Coupon> coupons
            = new ConcurrentHashMap<>();

    public CouponManager() {
        // 여러 쿠폰 등록
        coupons.put("신규가입_10%", new Coupon("신규가입_10%", 100));
        coupons.put("생일_20%", new Coupon("생일_20%", 50));
        coupons.put("추천_5%", new Coupon("추천_5%", 200));
    }

    public boolean issueCoupon(String couponName) {
        Coupon coupon = coupons.get(couponName);

        if (coupon == null) {
            return false;
        }

        return coupon.issue();
    }

    public int getRemainingCount(String couponName) {
        Coupon coupon = coupons.get(couponName);
        return coupon != null ? coupon.getRemainingCount() : -1;
    }
}
