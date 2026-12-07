package hyujik.concurrent.infra;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * MySQL · Redis 기반 동시성 제어 실험용 애플리케이션.
 * 테스트에서 이 애플리케이션을 2개 띄워 "서버 2대가 같은 DB와 Redis를 쓰는" 상황을 만든다.
 */
@SpringBootApplication
public class InfraApplication {

    public static void main(String[] args) {
        SpringApplication.run(InfraApplication.class, args);
    }
}
