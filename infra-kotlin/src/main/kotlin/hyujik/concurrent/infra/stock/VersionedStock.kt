package hyujik.concurrent.infra.stock

import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version

/**
 * 낙관적 락 실험용으로 같은 stock 테이블에 @Version을 붙여 한 번 더 매핑한 엔티티.
 * @Version이 있으면 JPA가 UPDATE에 `WHERE version = ?`를 붙이고, 바뀐 행이 0개면 OptimisticLockingFailureException이 난다.
 */
@Entity
@Table(name = "stock")
class VersionedStock(
    @Id
    val productId: Long,
    quantity: Int,
) {
    var quantity: Int = quantity
        protected set

    @Version
    var version: Long? = null
        protected set

    fun decrease(amount: Int): Boolean {
        if (quantity < amount) return false
        quantity -= amount
        return true
    }
}
