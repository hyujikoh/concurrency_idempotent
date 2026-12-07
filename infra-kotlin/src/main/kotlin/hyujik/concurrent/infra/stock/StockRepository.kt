package hyujik.concurrent.infra.stock

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface StockRepository : JpaRepository<Stock, Long> {

    /** 비관적 락: SELECT ... FOR UPDATE */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.productId = :productId")
    fun findByIdForUpdate(@Param("productId") productId: Long): Stock?

    /** 조건부 UPDATE: 재고 확인과 차감을 SQL 한 문장으로. 바뀐 행 수(0 또는 1)로 성공 여부를 안다 */
    @Modifying(clearAutomatically = true)
    @Query("update Stock s set s.quantity = s.quantity - :quantity where s.productId = :productId and s.quantity >= :quantity")
    fun decreaseIfEnough(@Param("productId") productId: Long, @Param("quantity") quantity: Int): Int
}

interface VersionedStockRepository : JpaRepository<VersionedStock, Long>
