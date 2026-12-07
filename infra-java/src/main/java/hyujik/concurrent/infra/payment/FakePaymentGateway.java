package hyujik.concurrent.infra.payment;

import org.springframework.stereotype.Component;

/**
 * 외부 결제 대행사(PG) 승인 호출을 흉내 낸다 (10ms).
 * "이미 결제했는지 확인"과 "결제 저장" 사이에 시간이 걸리는 실제 상황을 만든다.
 */
@Component
public class FakePaymentGateway {

    public void approve() {
        try {
            Thread.sleep(10);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("PG 승인 대기 중 인터럽트", e);
        }
    }
}
