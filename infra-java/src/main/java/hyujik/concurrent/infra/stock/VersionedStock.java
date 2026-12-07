package hyujik.concurrent.infra.stock;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * 낙관적 락 실험용으로 같은 stock 테이블에 @Version을 붙여 한 번 더 매핑한 엔티티.
 *
 * <p>@Version이 있으면 JPA가 UPDATE에 {@code WHERE version = ?}를 붙인다.
 * 그 사이 다른 트랜잭션이 먼저 고쳤다면 바뀐 행이 0개가 되고 OptimisticLockingFailureException이 난다.
 * (Stock 엔티티에 @Version을 붙이지 않은 이유: "락 없음" 실험에서 갱신 손실을 그대로 보여 주기 위해)
 */
@Entity
@Table(name = "stock")
public class VersionedStock {

    @Id
    private Long productId;

    private int quantity;

    @Version
    private Long version;

    protected VersionedStock() {
    }

    public boolean decrease(int amount) {
        if (quantity < amount) {
            return false;
        }
        quantity -= amount;
        return true;
    }

    public int getQuantity() {
        return quantity;
    }
}
