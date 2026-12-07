package hyujik.concurrent.infra.support

import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.MySQLContainer
import org.testcontainers.utility.DockerImageName

/** 실험에 쓰는 MySQL, Redis 컨테이너. 처음 접근할 때 한 번만 띄우고, 테스트 JVM이 끝나면 Testcontainers가 정리한다. */
object InfraContainers {

    private val mysql = MySQLContainer<Nothing>(DockerImageName.parse("mysql:8.0")).apply {
        withDatabaseName("concurrent")
        withUsername("test")
        withPassword("test")
        start()
    }

    private val redis = GenericContainer<Nothing>(DockerImageName.parse("redis:7.0")).apply {
        withExposedPorts(6379)
        start()
    }

    /** 애플리케이션 인스턴스가 같은 DB, 같은 Redis를 보도록 접속 정보를 만든다 */
    fun connectionProperties(): Map<String, Any> = mapOf(
        "spring.datasource.url" to mysql.jdbcUrl,
        "spring.datasource.username" to mysql.username,
        "spring.datasource.password" to mysql.password,
        "spring.data.redis.host" to redis.host,
        "spring.data.redis.port" to redis.getMappedPort(6379),
    )
}
