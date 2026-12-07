package hyujik.concurrent.infra.lock;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.function.Supplier;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.stereotype.Component;

/**
 * MySQL 네임드 락(GET_LOCK / RELEASE_LOCK)으로 만든 분산 락.
 *
 * <p>네임드 락은 "커넥션"에 붙는다. 락을 잡은 커넥션으로 풀어야 하므로 작업이 끝날 때까지 커넥션 하나를 붙잡고 있어야 한다.
 * 업무용 커넥션 풀을 같이 쓰면, 락을 기다리는 스레드들이 커넥션을 모두 차지해 정작 락을 잡은 스레드가
 * 업무 트랜잭션용 커넥션을 못 얻는 교착 상태가 생길 수 있다. 그래서 락 전용 풀을 따로 둔다.
 */
@Component
public class MysqlNamedLock implements DisposableBean {

    private static final int LOCK_TIMEOUT_SECONDS = 30;

    private final HikariDataSource lockDataSource;

    public MysqlNamedLock(DataSourceProperties properties,
                          @Value("${experiment.named-lock.pool-size}") int poolSize) {
        this.lockDataSource = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        this.lockDataSource.setPoolName("named-lock-pool");
        this.lockDataSource.setMaximumPoolSize(poolSize);
    }

    public <T> T executeWithLock(String lockName, Supplier<T> action) {
        try (Connection connection = lockDataSource.getConnection()) {
            acquire(connection, lockName);
            try {
                return action.get(); // 업무 로직은 자기 트랜잭션(업무용 풀)에서 실행되고, 여기로 돌아오기 전에 커밋된다
            } finally {
                release(connection, lockName);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("네임드 락 처리 중 오류: " + lockName, e);
        }
    }

    private void acquire(Connection connection, String lockName) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT GET_LOCK(?, ?)")) {
            statement.setString(1, lockName);
            statement.setInt(2, LOCK_TIMEOUT_SECONDS);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next() || resultSet.getInt(1) != 1) {
                    throw new IllegalStateException("네임드 락 획득 실패(시간 초과): " + lockName);
                }
            }
        }
    }

    private void release(Connection connection, String lockName) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
            statement.setString(1, lockName);
            statement.executeQuery().close();
        }
    }

    @Override
    public void destroy() {
        lockDataSource.close();
    }
}
