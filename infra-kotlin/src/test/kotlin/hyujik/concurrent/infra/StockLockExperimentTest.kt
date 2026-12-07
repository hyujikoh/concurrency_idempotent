package hyujik.concurrent.infra

import hyujik.concurrent.infra.lock.RedisSpinLock
import hyujik.concurrent.infra.stock.ConditionalUpdateStockService
import hyujik.concurrent.infra.stock.NamedLockStockFacade
import hyujik.concurrent.infra.stock.OptimisticLockStockFacade
import hyujik.concurrent.infra.stock.PessimisticLockStockService
import hyujik.concurrent.infra.stock.RedisLuaStockService
import hyujik.concurrent.infra.stock.RedisSpinLockStockFacade
import hyujik.concurrent.infra.stock.RedissonLockStockFacade
import hyujik.concurrent.infra.stock.StockDecreaser
import hyujik.concurrent.infra.stock.StockService
import hyujik.concurrent.infra.stock.SynchronizedStockFacade
import hyujik.concurrent.infra.stock.TransactionalSynchronizedStockService
import hyujik.concurrent.infra.support.AppInstances
import hyujik.concurrent.infra.support.ConcurrentRunner
import hyujik.concurrent.infra.support.ExperimentReport
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KClass
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder

/**
 * 시나리오 5. MySQL · Redis 재고 차감 실험 (Java 버전 StockLockExperimentTest와 같은 조건)
 *
 * 같은 애플리케이션 2대(server-a, server-b)가 MySQL 하나, Redis 하나를 함께 쓴다.
 * 요청 200건을 두 서버에 번갈아 보내고, 총재고 100개가 정확히 팔리는지 확인한다.
 * - 고경합: 상품 1개(재고 100)에 200건이 몰린다.
 * - 저경합: 상품 100개(각 재고 1)에 200건이 흩어진다. 상품마다 서버 a, b에서 1건씩 들어온다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class StockLockExperimentTest {

    enum class Contention(val label: String, val products: Int) {
        HIGH("고경합", 1),
        LOW("저경합", 100);

        val stockPerProduct: Int get() = TOTAL_STOCK / products

        /** 요청 0, 1 → 상품 1 / 요청 2, 3 → 상품 2 ... 같은 상품 요청이 서버 a, b로 하나씩 간다 */
        fun productFor(requestIndex: Int): Long = (requestIndex / 2 % products + 1).toLong()
    }

    enum class Store { MYSQL, REDIS }

    data class Outcome(val success: Int, val remaining: Int, val elapsedMillis: Long) {
        val consistent: Boolean
            get() = remaining >= 0 && success <= TOTAL_STOCK && success + remaining == TOTAL_STOCK
    }

    private val report = ExperimentReport(
        "재고 차감 실험 (Kotlin)",
        "전략", "서버", "경합", "요청", "성공", "남은 재고", "정합성", "소요(ms)", "비고",
    )

    private lateinit var servers: AppInstances

    @BeforeAll
    fun startServers() {
        servers = AppInstances.start(2)
        warmUp()
    }

    @AfterAll
    fun stopServers() {
        servers.close()
        report.writeTo("kotlin-stock")
    }

    @Test
    @Order(1)
    fun `락 없음 - 서버 1대에서도 갱신 손실로 재고가 틀어진다`() {
        assertBroken(experiment("락 없음", StockService::class, 1, Contention.HIGH))
    }

    @Test
    @Order(2)
    fun `@Synchronized - 서버 1대에서는 정확하다`() {
        assertSoldOut(experiment("@Synchronized", SynchronizedStockFacade::class, 1, Contention.HIGH))
    }

    @Test
    @Order(3)
    fun `@Synchronized - 서버 2대에서는 서로를 막지 못해 재고가 틀어진다`() {
        assertBroken(experiment("@Synchronized", SynchronizedStockFacade::class, 2, Contention.HIGH))
    }

    @Test
    @Order(4)
    fun `@Transactional + @Synchronized - 커밋 전에 락이 풀려 서버 1대에서도 재고가 틀어진다`() {
        assertBroken(
            experiment("@Transactional + @Synchronized", TransactionalSynchronizedStockService::class, 1, Contention.HIGH),
        )
    }

    @Test
    @Order(5)
    fun `비관적 락 - 서버 2대에서도 정확하다`() {
        Contention.entries.forEach { assertSoldOut(experiment("비관적 락", PessimisticLockStockService::class, 2, it)) }
    }

    @Test
    @Order(6)
    fun `낙관적 락 - 서버 2대에서도 정확하고 경합이 높을수록 재시도가 늘어난다`() {
        Contention.entries.forEach {
            assertSoldOut(
                experiment("낙관적 락", OptimisticLockStockFacade::class, 2, it) {
                    "재시도 ${servers.beans<OptimisticLockStockFacade>().sumOf { facade -> facade.retries() }}회"
                },
            )
        }
    }

    @Test
    @Order(7)
    fun `조건부 UPDATE - 서버 2대에서도 정확하다`() {
        Contention.entries.forEach { assertSoldOut(experiment("조건부 UPDATE", ConditionalUpdateStockService::class, 2, it)) }
    }

    @Test
    @Order(8)
    fun `MySQL 네임드 락 - 서버 2대에서도 정확하다`() {
        Contention.entries.forEach { assertSoldOut(experiment("MySQL 네임드 락", NamedLockStockFacade::class, 2, it)) }
    }

    @Test
    @Order(9)
    fun `Redis 스핀 락 - 서버 2대에서도 정확하지만 기다리는 동안 Redis에 요청을 계속 보낸다`() {
        Contention.entries.forEach {
            assertSoldOut(
                experiment("Redis 스핀 락", RedisSpinLockStockFacade::class, 2, it) {
                    "SET NX ${servers.beans<RedisSpinLock>().sumOf { lock -> lock.attempts() }}회"
                },
            )
        }
    }

    @Test
    @Order(10)
    fun `Redisson 분산 락 - 서버 2대에서도 정확하다`() {
        Contention.entries.forEach { assertSoldOut(experiment("Redisson 분산 락", RedissonLockStockFacade::class, 2, it)) }
    }

    @Test
    @Order(11)
    fun `Redis Lua 원자 차감 - 서버 2대에서도 정확하다`() {
        Contention.entries.forEach {
            assertSoldOut(experiment("Redis Lua 스크립트", RedisLuaStockService::class, 2, it, Store.REDIS) { "DB 미반영" })
        }
    }

    /** 데이터를 초기화하고, 요청 200건을 서버들에 번갈아 동시에 보낸 뒤, 결과를 표에 기록한다 */
    private fun experiment(
        strategy: String,
        type: KClass<out StockDecreaser>,
        serverCount: Int,
        contention: Contention,
        store: Store = Store.MYSQL,
        note: () -> String = { "" },
    ): Outcome = run(type, serverCount, contention, store).also { outcome ->
        report.add(
            strategy, "${serverCount}대", contention.label, REQUESTS, outcome.success, outcome.remaining,
            if (outcome.consistent) "정확" else "깨짐", outcome.elapsedMillis, note(),
        )
    }

    private fun run(type: KClass<out StockDecreaser>, serverCount: Int, contention: Contention, store: Store): Outcome {
        resetData(contention, store)
        val decreasers = servers.beans(type, serverCount)
        val success = AtomicInteger()

        val elapsedMillis = ConcurrentRunner.run(REQUESTS) { index ->
            val server = decreasers[index % serverCount] // 요청을 서버에 번갈아 보낸다
            if (server.decrease(contention.productFor(index), 1)) success.incrementAndGet()
        }

        return Outcome(success.get(), remaining(contention, store), elapsedMillis)
    }

    private fun resetData(contention: Contention, store: Store) {
        servers.jdbc().update("DELETE FROM stock")
        servers.jdbc().batchUpdate(
            "INSERT INTO stock (product_id, quantity, version) VALUES (?, ?, 0)",
            (1..contention.products).map { arrayOf<Any>(it, contention.stockPerProduct) },
        )
        servers.flushRedis()
        servers.beans<OptimisticLockStockFacade>().forEach { it.resetRetries() }
        servers.beans<RedisSpinLock>().forEach { it.resetAttempts() }

        if (store == Store.REDIS) {
            val redisStock = servers.bean<RedisLuaStockService>()
            (1..contention.products).forEach { redisStock.initialize(it.toLong(), contention.stockPerProduct) }
        }
    }

    private fun remaining(contention: Contention, store: Store): Int = when (store) {
        Store.REDIS -> servers.bean<RedisLuaStockService>().let { redisStock ->
            (1..contention.products).sumOf { redisStock.remaining(it.toLong()) }
        }
        Store.MYSQL -> servers.jdbc().queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM stock", Int::class.java) ?: 0
    }

    /** JIT 컴파일, 커넥션 풀, Redis 연결을 미리 데워서 첫 번째 실험만 느리게 나오는 것을 막는다 (기록하지 않음) */
    private fun warmUp() {
        listOf(
            StockService::class, PessimisticLockStockService::class, OptimisticLockStockFacade::class,
            ConditionalUpdateStockService::class, NamedLockStockFacade::class, RedisSpinLockStockFacade::class,
            RedissonLockStockFacade::class,
        ).forEach { run(it, 2, Contention.LOW, Store.MYSQL) }
        run(RedisLuaStockService::class, 2, Contention.LOW, Store.REDIS)
    }

    private fun assertSoldOut(outcome: Outcome) {
        assertThat(outcome.success).`as`("성공 건수").isEqualTo(TOTAL_STOCK)
        assertThat(outcome.remaining).`as`("남은 재고").isZero()
    }

    private fun assertBroken(outcome: Outcome) {
        assertThat(outcome.consistent)
            .`as`("정합성이 깨질 것으로 기대했다 (성공 %d건, 남은 재고 %d)", outcome.success, outcome.remaining)
            .isFalse()
    }

    private companion object {
        const val REQUESTS = 200
        const val TOTAL_STOCK = 100
    }
}
