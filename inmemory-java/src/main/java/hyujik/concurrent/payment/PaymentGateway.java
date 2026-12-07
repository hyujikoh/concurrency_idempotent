package hyujik.concurrent.payment;

/**
 * 외부 결제 대행사(PG) 승인 호출을 흉내 냅니다.
 *
 * <p>실제 결제는 네트워크를 거치므로 "이미 처리했는지 확인"과 "결제 저장" 사이에 시간이 걸립니다.
 * 이 지연이 있어야 확인과 저장이 분리된 구현의 race condition이 테스트에서 안정적으로 드러납니다.
 */
public final class PaymentGateway {

    private PaymentGateway() {
    }

    public static void approve() {
        try {
            Thread.sleep(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
