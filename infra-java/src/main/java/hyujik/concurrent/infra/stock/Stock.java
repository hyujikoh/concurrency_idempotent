package hyujik.concurrent.infra.stock;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 재고 (상품당 한 행) */
@Entity
@Table(name = "stock")
public class Stock {

    @Id
    private Long productId;

    private int quantity;

    protected Stock() {
    }

    public Stock(Long productId, int quantity) {
        this.productId = productId;
        this.quantity = quantity;
    }

    /** 메모리에서 값을 바꾸고, 트랜잭션 커밋 때 JPA 변경 감지가 UPDATE를 보낸다 */
    public boolean decrease(int amount) {
        if (quantity < amount) {
            return false;
        }
        quantity -= amount;
        return true;
    }

    public Long getProductId() {
        return productId;
    }

    public int getQuantity() {
        return quantity;
    }
}
