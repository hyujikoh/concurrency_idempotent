package hyujik.concurrent.infra.virtualthread;

import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * DB에 동시에 들어가는 요청 수를 커넥션 수만큼으로 제한한다 (벌크헤드).
 *
 * <p>가상 스레드는 요청마다 하나씩 만들어지므로, 스레드 풀이 해 주던 "동시 실행 수 제한"이 사라진다.
 * 그러면 모든 요청이 커넥션 풀 앞에서 기다리다 커넥션 대기 시간(connection-timeout)을 넘겨 실패한다.
 * 세마포어로 커넥션 수만큼만 들여보내면, 나머지는 시간 제한이 없는 세마포어 앞에서 기다린다.
 * 기다리는 가상 스레드는 park되므로 캐리어 스레드를 붙잡지 않는다.
 */
@Service
public class BulkheadQueryService {

    private final SlowQueryService slowQueryService;
    private final Semaphore permits;

    public BulkheadQueryService(SlowQueryService slowQueryService,
                                @Value("${spring.datasource.hikari.maximum-pool-size}") int connectionPoolSize) {
        this.slowQueryService = slowQueryService;
        this.permits = new Semaphore(connectionPoolSize, true);
    }

    public void query() throws InterruptedException {
        permits.acquire();
        try {
            slowQueryService.query();
        } finally {
            permits.release();
        }
    }

    /** 세마포어 앞에서 기다리는 요청 수 */
    public int waitingCount() {
        return permits.getQueueLength();
    }
}
