package hyujik.concurrent.infra.support;

import java.util.Map;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 실험에 쓰는 MySQL, Redis 컨테이너. 테스트 JVM에서 한 번만 띄우고, 끝나면 Testcontainers가 정리한다.
 */
public final class InfraContainers {

    public static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))
            .withDatabaseName("concurrent")
            .withUsername("test")
            .withPassword("test");

    public static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.0"))
            .withExposedPorts(6379);

    static {
        MYSQL.start();
        REDIS.start();
    }

    private InfraContainers() {
    }

    /** 애플리케이션 인스턴스가 같은 DB, 같은 Redis를 보도록 접속 정보를 만든다 */
    public static Map<String, Object> connectionProperties() {
        return Map.of(
                "spring.datasource.url", MYSQL.getJdbcUrl(),
                "spring.datasource.username", MYSQL.getUsername(),
                "spring.datasource.password", MYSQL.getPassword(),
                "spring.data.redis.host", REDIS.getHost(),
                "spring.data.redis.port", REDIS.getMappedPort(6379));
    }
}
