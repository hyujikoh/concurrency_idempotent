package hyujik.concurrent.infra.stock

import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 재고 (상품당 한 행) */
@Entity
@Table(name = "stock")
class Stock(
    @Id
    val productId: Long,
    quantity: Int,
) {
    var quantity: Int = quantity
        protected set

    /** 메모리에서 값을 바꾸고, 트랜잭션 커밋 때 JPA 변경 감지가 UPDATE를 보낸다 */
    fun decrease(amount: Int): Boolean {
        if (quantity < amount) return false
        quantity -= amount
        return true
    }
}
