package hyujik.concurrent.virtualthread;

import java.time.Duration;

/**
 * 외부 창고 시스템 API를 흉내 낸다. 호출하면 응답이 올 때까지 스레드가 기다린다 (블로킹 I/O).
 */
public class WarehouseApi {

    private final Duration latency;

    public WarehouseApi(Duration latency) {
        this.latency = latency;
    }

    /** 창고에 실재고가 있는지 확인한다 */
    public void confirmStock() throws InterruptedException {
        Thread.sleep(latency);
    }
}
