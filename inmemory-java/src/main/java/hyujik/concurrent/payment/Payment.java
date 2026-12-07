package hyujik.concurrent.payment;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class Payment {
    // 동시에 생성해도 겹치지 않는 ID (System.nanoTime()은 같은 값이 나올 수 있어 저장소에서 서로 덮어썼다)
    private static final AtomicLong SEQUENCE = new AtomicLong();

    private final Long id;
    private final int amount;
    private final String userId;
    private final LocalDateTime createdAt;

    private Payment(Long id, int amount, String userId) {
        this.id = id;
        this.amount = amount;
        this.userId = userId;
        this.createdAt = LocalDateTime.now();
    }

    public static Payment create(int amount, String userId) {
        Long id = generateId(); // 간단한 ID 생성
        return new Payment(id, amount, userId);
    }

    private static Long generateId() {
        return SEQUENCE.incrementAndGet(); // 간단한 ID 생성 (실무에서는 DB 시퀀스 사용)
    }

    public Long getId() {
        return id;
    }

    public int getAmount() {
        return amount;
    }

    public String getUserId() {
        return userId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}

