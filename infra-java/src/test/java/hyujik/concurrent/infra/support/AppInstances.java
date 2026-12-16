package hyujik.concurrent.infra.support;

import hyujik.concurrent.infra.InfraApplication;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 같은 애플리케이션을 여러 개 띄워 "서버 여러 대"를 흉내 낸다.
 *
 * <p>각 인스턴스는 자기만의 Spring 컨텍스트(빈, 락 객체, 메모리 캐시, 커넥션 풀, Redis 클라이언트)를 갖고,
 * DB와 Redis만 공유한다. 실제로 서버를 여러 대 띄운 것과 같은 조건이다.
 */
public final class AppInstances implements AutoCloseable {

    private final List<ConfigurableApplicationContext> contexts;

    private AppInstances(List<ConfigurableApplicationContext> contexts) {
        this.contexts = contexts;
    }

    public static AppInstances start(int count) {
        return start(count, new String[0]);
    }

    /**
     * @param properties 이 실험에서만 바꿀 설정 (예: {@code "spring.datasource.hikari.connection-timeout=500"})
     */
    public static AppInstances start(int count, String... properties) {
        List<ConfigurableApplicationContext> contexts = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            contexts.add(new SpringApplicationBuilder(InfraApplication.class)
                    .web(WebApplicationType.NONE)
                    .properties(InfraContainers.connectionProperties())
                    .properties("spring.application.name=server-" + (char) ('a' + i))
                    .properties(properties)
                    .run());
        }
        return new AppInstances(contexts);
    }

    /** 앞에서부터 serverCount대의 서버에서 같은 타입의 빈을 하나씩 꺼낸다 */
    public <T> List<T> beans(Class<T> type, int serverCount) {
        return contexts.subList(0, serverCount).stream().map(context -> context.getBean(type)).toList();
    }

    public <T> List<T> beans(Class<T> type) {
        return beans(type, contexts.size());
    }

    public <T> T bean(Class<T> type) {
        return contexts.getFirst().getBean(type);
    }

    public JdbcTemplate jdbc() {
        return bean(JdbcTemplate.class);
    }

    public void flushRedis() {
        bean(StringRedisTemplate.class).execute((RedisCallback<Void>) connection -> {
            flushAll(connection);
            return null;
        });
    }

    private static void flushAll(RedisConnection connection) {
        connection.serverCommands().flushAll();
    }

    @Override
    public void close() {
        contexts.forEach(ConfigurableApplicationContext::close);
    }
}
