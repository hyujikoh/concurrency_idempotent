package hyujik.concurrent.coupon;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class Coupon {
    private final String name;
    private final AtomicInteger remainingCount;

    public Coupon(String name, int initialCount) {
        this.name = name;
        this.remainingCount = new AtomicInteger(initialCount);
    }

    public boolean issue() {
        while (true) {
            int current = remainingCount.get();

            if (current <= 0) {
                return false; // 쿠폰 소진
            }

            if (remainingCount.compareAndSet(current, current - 1)) {
                return true;
            }
        }
    }

    public int getRemainingCount() {
        return remainingCount.get();
    }
}
