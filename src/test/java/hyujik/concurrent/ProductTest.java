package hyujik.concurrent;

import hyujik.concurrent.product.AtomicProduct;
import hyujik.concurrent.product.LockProduct;
import hyujik.concurrent.product.Product;
import hyujik.concurrent.product.SynchronizedProduct;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class ProductTest {
    @Test
    @DisplayName("동시성 제어 없으면 재고가 초과 판매됨")
    void race_condition_재현_테스트() throws InterruptedException {
        // Given: 한정판 상품 100개
        Product product = new Product(1L, "한정판 운동화", 100);

        // When: 100명이 동시에 1개씩 구매
        ConcurrencyTestHelper.executeConcurrently(100, () -> {
            product.decreaseStockUnsafe(1);
        });


        System.out.printf("남은 재고: %d%n", product.getStock());

        // 재고는 0 동시성 이슈 떄문에 0 이 안나옴
        assertNotEquals(0, product.getStock());
    }


    @Test
    @DisplayName("synchronized로 재고를 정확히 관리")
    void synchronized_재고_관리_테스트() throws InterruptedException {
        // Given: 한정판 상품 100개
        SynchronizedProduct product = new SynchronizedProduct(1L, "한정판 운동화", 100);

        // When: 100명이 동시에 1개씩 구매
        AtomicInteger successCount = new AtomicInteger();

        ConcurrencyTestHelper.executeConcurrently(100, () -> {
            if (product.decreaseStock(1)) {
                successCount.getAndIncrement();
            }
        });

        // Then: 100명 모두 성공, 재고 0
        assertEquals(100, successCount.get());
        assertEquals(0, product.getStock());
    }

    @Test
    @DisplayName("ReentrantLock으로 재고를 정확히 관리")
    void reentrantLock_재고_관리_테스트() throws InterruptedException {
        // Given: 한정판 상품 100개
        LockProduct product = new LockProduct(1L, "한정판 운동화", 100);

        // When: 100명이 동시에 1개씩 구매
        AtomicInteger successCount = new AtomicInteger(0);

        ConcurrencyTestHelper.executeConcurrently(100, () -> {
            try {
                if (product.decreaseStock(1)) {
                    successCount.incrementAndGet();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (TimeoutException e) {
                throw new RuntimeException(e);
            }
        });

        // Then
        assertEquals(100, successCount.get());
        assertEquals(0, product.getStock());
    }

    @Test
    @DisplayName("AtomicInteger로 재고 관리")
    void atomic_재고_관리_테스트() throws InterruptedException {
        // Given
        AtomicProduct product = new AtomicProduct(1L, "한정판 운동화", 100);

        // When: 100명이 동시에 1개씩 구매
        AtomicInteger successCount = new AtomicInteger(0);

        ConcurrencyTestHelper.executeConcurrently(100, () -> {
            if (product.decreaseStock(1)) {
                successCount.incrementAndGet();
            }
        });

        // Then
        assertEquals(100, successCount.get());
        assertEquals(0, product.getStock());
    }

    @Test
    @DisplayName("ConcurrentHashMap으로 여러 쿠폰 동시 발급")
    void concurrentHashMap_쿠폰_발급_테스트() throws InterruptedException {
        // Given
        CouponManager manager = new CouponManager();

        // When: 100명이 동시에 "신규가입_10%" 쿠폰 요청
        AtomicInteger successCount = new AtomicInteger(0);

        ConcurrencyTestHelper.executeConcurrently(150, () -> {
            if (manager.issueCoupon("신규가입_10%")) {
                successCount.incrementAndGet();
            }
        });

        // Then: 100명만 발급 (초과 요청은 실패)
        assertEquals(100, successCount.get());
        assertEquals(0, manager.getRemainingCount("신규가입_10%"));
    }

}
