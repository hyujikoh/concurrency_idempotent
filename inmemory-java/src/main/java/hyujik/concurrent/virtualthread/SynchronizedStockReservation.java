package hyujik.concurrent.virtualthread;

/**
 * synchronized로 보호하는 재고 예약.
 *
 * <p>JDK 21~23의 가상 스레드는 synchronized 안에서 기다리거나, synchronized에 들어가려고 기다리는 동안
 * 캐리어 스레드(실제 OS 스레드)에서 내려오지 못한다. 이것을 고정(pinning)이라고 한다.
 * JDK 24부터는 JEP 491로 이 제약이 사라졌다.
 */
public class SynchronizedStockReservation implements StockReservation {

    private final WarehouseApi warehouseApi;
    private int reserved;

    public SynchronizedStockReservation(WarehouseApi warehouseApi) {
        this.warehouseApi = warehouseApi;
    }

    @Override
    public synchronized void reserve() throws InterruptedException {
        warehouseApi.confirmStock(); // 락을 잡은 채 I/O를 기다린다
        reserved++;
    }

    @Override
    public synchronized int reservedCount() {
        return reserved;
    }
}
