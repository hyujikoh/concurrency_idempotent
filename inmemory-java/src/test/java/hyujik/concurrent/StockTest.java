package hyujik.concurrent;

import hyujik.concurrent.product.AtomicProduct;
import hyujik.concurrent.product.LockProduct;
import hyujik.concurrent.product.Product;
import hyujik.concurrent.product.SynchronizedProduct;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 시나리오 1. 한정판 재고 차감
 *
 * <p>재고(100)보다 많은 요청(150)을 동시에 보냅니다. 요청 수와 재고가 같으면 모든 요청이 "재고 있음" 검사를 통과해도
 * 결과가 맞게 나오므로, 검사와 차감이 따로 노는 잘못된 구현을 걸러내지 못합니다.
 *
 * <p>정합성 기준: {@code 남은 재고 >= 0} 이고 {@code 성공 수 + 남은 재고 == 초기 재고}
 *
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
class StockTest {

    private static final int INITIAL_STOCK = 100;
    private static final int REQUEST_COUNT = 150;

    @Test
    @DisplayName("동시성 제어가 없으면 재고보다 많이 팔리거나 차감이 사라진다")
    void race_condition_재현_테스트() throws InterruptedException {
        // Given: 한정판 상품 100개
        Product product = new Product(1L, "한정판 운동화", INITIAL_STOCK);
        AtomicInteger successCount = new AtomicInteger();

        // When: 150명이 동시에 1개씩 구매
        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT, () -> {
            if (product.decreaseStockUnsafe(1)) {
                successCount.incrementAndGet();
            }
        });

        System.out.printf("[동시성 제어 없음] 성공 %d건, 남은 재고 %d%n", successCount.get(), product.getStock());

        // Then: 정합성이 깨진다 (초과 판매 또는 갱신 손실)
        assertFalse(isConsistent(successCount.get(), product.getStock()),
                () -> "정합성이 깨질 것으로 기대했지만 유지됨: 성공 " + successCount.get() + ", 재고 " + product.getStock());
    }

    @Test
    @DisplayName("synchronized로 재고를 정확히 관리")
    void synchronized_재고_관리_테스트() throws InterruptedException {
        SynchronizedProduct product = new SynchronizedProduct(1L, "한정판 운동화", INITIAL_STOCK);
        AtomicInteger successCount = new AtomicInteger();

        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT, () -> {
            if (product.decreaseStock(1)) {
                successCount.incrementAndGet();
            }
        });

        // Then: 100명만 성공, 재고 0, 나머지 50명은 재고 부족으로 실패
        assertSoldOutExactly(successCount.get(), product.getStock());
    }

    @Test
    @DisplayName("ReentrantLock으로 재고를 정확히 관리")
    void reentrantLock_재고_관리_테스트() throws InterruptedException {
        LockProduct product = new LockProduct(1L, "한정판 운동화", INITIAL_STOCK);
        AtomicInteger successCount = new AtomicInteger();

        // tryLock 타임아웃(TimeoutException)이 나면 헬퍼가 테스트를 실패시킨다
        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT, () -> {
            if (product.decreaseStock(1)) {
                successCount.incrementAndGet();
            }
        });

        assertSoldOutExactly(successCount.get(), product.getStock());
    }

    @Test
    @DisplayName("AtomicInteger(CAS)로 재고를 정확히 관리")
    void atomic_재고_관리_테스트() throws InterruptedException {
        AtomicProduct product = new AtomicProduct(1L, "한정판 운동화", INITIAL_STOCK);
        AtomicInteger successCount = new AtomicInteger();

        ConcurrencyTestHelper.executeConcurrently(REQUEST_COUNT, () -> {
            if (product.decreaseStock(1)) {
                successCount.incrementAndGet();
            }
        });

        assertSoldOutExactly(successCount.get(), product.getStock());
    }

    private static boolean isConsistent(int successCount, int remainingStock) {
        return remainingStock >= 0
                && successCount <= INITIAL_STOCK
                && successCount + remainingStock == INITIAL_STOCK;
    }

    private static void assertSoldOutExactly(int successCount, int remainingStock) {
        assertEquals(INITIAL_STOCK, successCount, "성공 건수는 초기 재고와 같아야 한다");
        assertEquals(0, remainingStock, "남은 재고는 0이어야 한다");
    }
}
