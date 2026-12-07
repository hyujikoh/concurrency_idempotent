package hyujik.concurrent.infra.lock

import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties
import org.springframework.stereotype.Component

/**
 * MySQL 네임드 락(GET_LOCK / RELEASE_LOCK)으로 만든 분산 락.
 *
 * 네임드 락은 "커넥션"에 붙는다. 락을 잡은 커넥션으로 풀어야 하므로 작업이 끝날 때까지 커넥션 하나를 붙잡고 있어야 한다.
 * 업무용 커넥션 풀을 같이 쓰면 락을 기다리는 스레드들이 커넥션을 모두 차지해 교착 상태가 생길 수 있어서, 락 전용 풀을 따로 둔다.
 */
@Component
class MysqlNamedLock(
    properties: DataSourceProperties,
    @Value("\${experiment.named-lock.pool-size}") poolSize: Int,
) : DisposableBean {

    private val lockDataSource: HikariDataSource =
        properties.initializeDataSourceBuilder().type(HikariDataSource::class.java).build().apply {
            poolName = "named-lock-pool"
            maximumPoolSize = poolSize
        }

    fun <T> executeWithLock(lockName: String, action: () -> T): T =
        lockDataSource.connection.use { connection ->
            connection.acquire(lockName)
            try {
                action() // 업무 로직은 자기 트랜잭션(업무용 풀)에서 실행되고, 여기로 돌아오기 전에 커밋된다
            } finally {
                connection.release(lockName)
            }
        }

    private fun Connection.acquire(lockName: String) {
        prepareStatement("SELECT GET_LOCK(?, ?)").use { statement ->
            statement.setString(1, lockName)
            statement.setInt(2, LOCK_TIMEOUT_SECONDS)
            statement.executeQuery().use { resultSet ->
                check(resultSet.next() && resultSet.getInt(1) == 1) { "네임드 락 획득 실패(시간 초과): $lockName" }
            }
        }
    }

    private fun Connection.release(lockName: String) {
        prepareStatement("SELECT RELEASE_LOCK(?)").use { statement ->
            statement.setString(1, lockName)
            statement.executeQuery().close()
        }
    }

    override fun destroy() = lockDataSource.close()

    private companion object {
        const val LOCK_TIMEOUT_SECONDS = 30
    }
}
