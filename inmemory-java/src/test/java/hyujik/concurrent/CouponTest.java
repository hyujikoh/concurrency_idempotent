package hyujik.concurrent;

import hyujik.concurrent.coupon.CouponManager;
import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 시나리오 2. 선착순 쿠폰 발급
 *
 * <p>{@link CouponManager}는 쿠폰 종류를 ConcurrentHashMap에 보관하지만, 맵은 생성자에서 채운 뒤 읽기만 합니다.
 * 이 테스트가 실제로 검증하는 것은 각 쿠폰의 남은 수량을 차감하는 AtomicInteger CAS 루프입니다.
 *
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
class CouponTest {

    @Test
    @DisplayName("쿠폰 수량보다 많이 요청해도 수량만큼만 발급된다 (AtomicInteger CAS)")
    void 쿠폰_선착순_발급_테스트() throws InterruptedException {
        // Given: "신규가입_10%" 쿠폰 100장
        CouponManager manager = new CouponManager();
        AtomicInteger successCount = new AtomicInteger(0);

        // When: 150명이 동시에 같은 쿠폰을 요청
        ConcurrencyTestHelper.executeConcurrently(150, () -> {
            if (manager.issueCoupon("신규가입_10%")) {
                successCount.incrementAndGet();
            }
        });

        // Then: 100명만 발급 (초과 요청 50건은 실패), 다른 쿠폰 수량은 그대로
        assertEquals(100, successCount.get());
        assertEquals(0, manager.getRemainingCount("신규가입_10%"));
        assertEquals(50, manager.getRemainingCount("생일_20%"));
    }
}
