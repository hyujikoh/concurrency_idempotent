package hyujik.concurrent.infra.support

import hyujik.concurrent.infra.InfraApplication
import kotlin.reflect.KClass
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.data.redis.core.RedisCallback
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.JdbcTemplate

/**
 * 같은 애플리케이션을 여러 개 띄워 "서버 여러 대"를 흉내 낸다.
 * 각 인스턴스는 자기만의 Spring 컨텍스트(빈, 락 객체, 메모리 캐시, 커넥션 풀, Redis 클라이언트)를 갖고 DB와 Redis만 공유한다.
 */
class AppInstances private constructor(private val contexts: List<ConfigurableApplicationContext>) : AutoCloseable {

    /** 앞에서부터 serverCount대의 서버에서 같은 타입의 빈을 하나씩 꺼낸다 */
    fun <T : Any> beans(type: KClass<T>, serverCount: Int = contexts.size): List<T> =
        contexts.take(serverCount).map { it.getBean(type.java) }

    inline fun <reified T : Any> beans(): List<T> = beans(T::class)

    inline fun <reified T : Any> bean(): T = beans(T::class, 1).first()

    fun jdbc(): JdbcTemplate = bean()

    fun flushRedis() {
        bean<StringRedisTemplate>().execute(RedisCallback<Unit> { connection -> connection.serverCommands().flushAll() })
    }

    override fun close() = contexts.forEach { it.close() }

    companion object {
        fun start(count: Int): AppInstances = AppInstances(
            List(count) { index ->
                SpringApplicationBuilder(InfraApplication::class.java)
                    .web(WebApplicationType.NONE)
                    .properties(InfraContainers.connectionProperties())
                    .properties("spring.application.name=server-${'a' + index}")
                    .run()
            },
        )
    }
}
