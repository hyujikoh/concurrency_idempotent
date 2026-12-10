package hyujik.concurrent.infra.virtualthread;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * DB를 한 번 다녀오는 요청 (상품 상세 조회 같은). 쿼리 하나에 10ms가 걸리도록 흉내 낸다.
 *
 * <p>커넥션 풀이 10개이므로 이 서비스의 처리량은 스레드 종류와 상관없이 초당 약 1,000건이 상한이다.
 */
@Service
public class SlowQueryService {

    private final JdbcTemplate jdbcTemplate;

    public SlowQueryService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void query() {
        jdbcTemplate.queryForObject("SELECT SLEEP(0.01)", Integer.class);
    }
}
