package hyujik.concurrent.product

/**
 * Kotlin에는 synchronized 키워드가 없습니다.
 * 메서드에 붙이는 @Synchronized가 Java의 synchronized 메서드와 같은 바이트코드를 만듭니다.
 */
class SynchronizedProduct(val id: Long, val name: String, initialStock: Int) {

    private var currentStock: Int = initialStock

    // 읽기도 같은 모니터로 보호해야 다른 스레드가 쓴 최신 값이 보인다 (가시성)
    val stock: Int
        @Synchronized get() = currentStock

    @Synchronized
    fun decreaseStock(quantity: Int): Boolean {
        if (currentStock < quantity) return false // 재고 부족
        Thread.sleep(1) // 시뮬레이션
        currentStock -= quantity
        return true
    }
}
