package hyujik.concurrent.product

/**
 * 동시성 제어가 없는 재고. race condition을 재현하기 위한 기준선입니다.
 */
class Product(val id: Long, val name: String, initialStock: Int) {

    var stock: Int = initialStock
        private set

    // 동시성 제어 없음: 검사(stock >= quantity)와 차감(stock -= quantity) 사이에 다른 스레드가 끼어들 수 있다
    fun decreaseStockUnsafe(quantity: Int): Boolean {
        if (stock < quantity) return false
        Thread.sleep(1) // 시뮬레이션: 실제 처리 시간
        stock -= quantity // Race Condition 발생 지점 (읽기-계산-쓰기가 원자적이지 않음)
        return true
    }
}
