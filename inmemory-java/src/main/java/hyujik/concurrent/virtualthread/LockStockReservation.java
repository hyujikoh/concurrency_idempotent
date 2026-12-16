package hyujik.concurrent.virtualthread;

import java.util.concurrent.locks.ReentrantLock;

/**
 * ReentrantLock으로 보호하는 재고 예약.
 *
 * <p>ReentrantLock은 락의 주인을 가상 스레드로 기록하고, 기다리는 스레드를 LockSupport.park로 재운다.
 * 가상 스레드는 park되면 캐리어에서 내려오므로, JDK 버전과 상관없이 고정되지 않는다.
 */
public class LockStockReservation implements StockReservation {

    private final WarehouseApi warehouseApi;
    private final ReentrantLock lock = new ReentrantLock();
    private int reserved;

    public LockStockReservation(WarehouseApi warehouseApi) {
        this.warehouseApi = warehouseApi;
    }

    @Override
    public void reserve() throws InterruptedException {
        lock.lock();
        try {
            warehouseApi.confirmStock(); // 락을 잡은 채 I/O를 기다린다
            reserved++;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int reservedCount() {
        lock.lock();
        try {
            return reserved;
        } finally {
            lock.unlock();
        }
    }
}
