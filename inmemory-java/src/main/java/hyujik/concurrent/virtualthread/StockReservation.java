package hyujik.concurrent.virtualthread;

/**
 * 재고 예약. 락을 잡은 채 외부 창고 API로 실재고를 확인한 뒤 예약 수를 늘린다.
 *
 * <p>락 안에서 I/O를 기다리는 코드는 흔하다 (외부 API, DB 조회, 파일 읽기).
 * 플랫폼 스레드에서는 어떤 락을 써도 같지만, 가상 스레드에서는 락 종류에 따라 결과가 달라진다.
 */
public interface StockReservation {

    void reserve() throws InterruptedException;

    int reservedCount();
}
