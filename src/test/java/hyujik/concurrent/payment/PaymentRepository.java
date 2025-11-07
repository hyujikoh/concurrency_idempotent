package hyujik.concurrent.payment;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Repository;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
@Repository
public class PaymentRepository {
    // 메모리 기반 저장소 (실무에서는 실제 DB)
    private final Map<Long, Payment> storage = new ConcurrentHashMap<>();

    public Payment save(Payment payment) {
        storage.put(payment.getId(), payment);
        return payment;
    }

    public Optional<Payment> findById(Long id) {
        return Optional.ofNullable(storage.get(id));
    }

    public List<Payment> findByUserId(String userId) {
        return storage.values().stream()
                .filter(payment -> payment.getUserId().equals(userId))
                .collect(Collectors.toList());
    }

    public int countByUserId(String userId) {
        return (int) storage.values().stream()
                .filter(payment -> payment.getUserId().equals(userId))
                .count();
    }

    public void clear() {
        storage.clear();
    }
}

