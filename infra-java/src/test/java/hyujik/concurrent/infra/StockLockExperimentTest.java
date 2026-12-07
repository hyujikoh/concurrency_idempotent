package hyujik.concurrent.infra;

import hyujik.concurrent.infra.lock.RedisSpinLock;
import hyujik.concurrent.infra.stock.ConditionalUpdateStockService;
import hyujik.concurrent.infra.stock.NamedLockStockFacade;
import hyujik.concurrent.infra.stock.OptimisticLockStockFacade;
import hyujik.concurrent.infra.stock.PessimisticLockStockService;
import hyujik.concurrent.infra.stock.RedisLuaStockService;
import hyujik.concurrent.infra.stock.RedisSpinLockStockFacade;
import hyujik.concurrent.infra.stock.RedissonLockStockFacade;
import hyujik.concurrent.infra.stock.StockDecreaser;
import hyujik.concurrent.infra.stock.StockService;
import hyujik.concurrent.infra.stock.SynchronizedStockFacade;
import hyujik.concurrent.infra.stock.TransactionalSynchronizedStockService;
import hyujik.concurrent.infra.support.AppInstances;
import hyujik.concurrent.infra.support.ConcurrentRunner;
import hyujik.concurrent.infra.support.ExperimentReport;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * 시나리오 5. MySQL · Redis 재고 차감 실험
 *
 * <p>같은 애플리케이션 2대(server-a, server-b)가 MySQL 하나, Redis 하나를 함께 쓴다.
 * 요청 200건을 두 서버에 번갈아 보내고, 총재고 100개가 정확히 팔리는지 확인한다.
 *
 * <ul>
 *     <li>고경합: 상품 1개(재고 100)에 200건이 몰린다. (선착순 한정판)</li>
 *     <li>저경합: 상품 100개(각 재고 1)에 200건이 흩어진다. 상품마다 서버 a, b에서 1건씩 들어온다. (일반 상품)</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class StockLockExperimentTest {

    private static final int REQUESTS = 200;
    private static final int TOTAL_STOCK = 100;

    enum Contention {
        HIGH("고경합", 1),
        LOW("저경합", 100);

        private final String label;
        private final int products;

        Contention(String label, int products) {
            this.label = label;
            this.products = products;
        }

        int stockPerProduct() {
            return TOTAL_STOCK / products;
        }

        /** 요청 0, 1 → 상품 1 / 요청 2, 3 → 상품 2 ... 같은 상품 요청이 서버 a, b로 하나씩 간다 (요청 i는 서버 i % 2) */
        long productFor(int requestIndex) {
            return (requestIndex / 2) % products + 1;
        }
    }

    enum Store {MYSQL, REDIS}

    record Outcome(int success, int remaining, long elapsedMillis) {
        boolean consistent() {
            return remaining >= 0 && success <= TOTAL_STOCK && success + remaining == TOTAL_STOCK;
        }
    }

    private final ExperimentReport report = new ExperimentReport("재고 차감 실험 (Java)",
            "전략", "서버", "경합", "요청", "성공", "남은 재고", "정합성", "소요(ms)", "비고");

    private AppInstances servers;

    @BeforeAll
    void startServers() throws InterruptedException {
        servers = AppInstances.start(2);
        warmUp();
    }

    @AfterAll
    void stopServers() {
        servers.close();
        report.writeTo("java-stock");
    }

    @Test
    @Order(1)
    @DisplayName("락 없음: 서버 1대에서도 갱신 손실로 재고가 틀어진다")
    void noLock() throws InterruptedException {
        assertBroken(experiment("락 없음", StockService.class, 1, Contention.HIGH, Store.MYSQL));
    }

    @Test
    @Order(2)
    @DisplayName("synchronized: 서버 1대에서는 정확하다")
    void synchronizedOnOneServer() throws InterruptedException {
        assertSoldOut(experiment("synchronized", SynchronizedStockFacade.class, 1, Contention.HIGH, Store.MYSQL));
    }

    @Test
    @Order(3)
    @DisplayName("synchronized: 서버 2대에서는 서로를 막지 못해 재고가 틀어진다")
    void synchronizedOnTwoServers() throws InterruptedException {
        assertBroken(experiment("synchronized", SynchronizedStockFacade.class, 2, Contention.HIGH, Store.MYSQL));
    }

    @Test
    @Order(4)
    @DisplayName("@Transactional + synchronized: 커밋 전에 락이 풀려 서버 1대에서도 재고가 틀어진다")
    void transactionalSynchronized() throws InterruptedException {
        assertBroken(experiment("@Transactional + synchronized", TransactionalSynchronizedStockService.class,
                1, Contention.HIGH, Store.MYSQL));
    }

    @Test
    @Order(5)
    @DisplayName("비관적 락(SELECT ... FOR UPDATE): 서버 2대에서도 정확하다")
    void pessimisticLock() throws InterruptedException {
        for (Contention contention : Contention.values()) {
            assertSoldOut(experiment("비관적 락", PessimisticLockStockService.class, 2, contention, Store.MYSQL));
        }
    }

    @Test
    @Order(6)
    @DisplayName("낙관적 락(@Version + 재시도): 서버 2대에서도 정확하고, 경합이 높을수록 재시도가 늘어난다")
    void optimisticLock() throws InterruptedException {
        for (Contention contention : Contention.values()) {
            assertSoldOut(experiment("낙관적 락", OptimisticLockStockFacade.class, 2, contention, Store.MYSQL,
                    () -> "재시도 " + sum(servers.beans(OptimisticLockStockFacade.class), OptimisticLockStockFacade::retries) + "회"));
        }
    }

    @Test
    @Order(7)
    @DisplayName("조건부 UPDATE(WHERE quantity >= ?): 서버 2대에서도 정확하다")
    void conditionalUpdate() throws InterruptedException {
        for (Contention contention : Contention.values()) {
            assertSoldOut(experiment("조건부 UPDATE", ConditionalUpdateStockService.class, 2, contention, Store.MYSQL));
        }
    }

    @Test
    @Order(8)
    @DisplayName("MySQL 네임드 락(GET_LOCK): 서버 2대에서도 정확하다")
    void mysqlNamedLock() throws InterruptedException {
        for (Contention contention : Contention.values()) {
            assertSoldOut(experiment("MySQL 네임드 락", NamedLockStockFacade.class, 2, contention, Store.MYSQL));
        }
    }

    @Test
    @Order(9)
    @DisplayName("Redis 스핀 락(SET NX 반복): 서버 2대에서도 정확하지만 기다리는 동안 Redis에 요청을 계속 보낸다")
    void redisSpinLock() throws InterruptedException {
        for (Contention contention : Contention.values()) {
            assertSoldOut(experiment("Redis 스핀 락", RedisSpinLockStockFacade.class, 2, contention, Store.MYSQL,
                    () -> "SET NX " + sum(servers.beans(RedisSpinLock.class), RedisSpinLock::attempts) + "회"));
        }
    }

    @Test
    @Order(10)
    @DisplayName("Redisson 분산 락(pub/sub 대기): 서버 2대에서도 정확하다")
    void redissonLock() throws InterruptedException {
        for (Contention contention : Contention.values()) {
            assertSoldOut(experiment("Redisson 분산 락", RedissonLockStockFacade.class, 2, contention, Store.MYSQL));
        }
    }

    @Test
    @Order(11)
    @DisplayName("Redis Lua 원자 차감: 서버 2대에서도 정확하다 (재고를 Redis에 둠)")
    void redisLua() throws InterruptedException {
        for (Contention contention : Contention.values()) {
            assertSoldOut(experiment("Redis Lua 스크립트", RedisLuaStockService.class, 2, contention, Store.REDIS,
                    () -> "DB 미반영"));
        }
    }

    private Outcome experiment(String strategy, Class<? extends StockDecreaser> type, int serverCount,
                               Contention contention, Store store) throws InterruptedException {
        return experiment(strategy, type, serverCount, contention, store, () -> "");
    }

    /**
     * 데이터를 초기화하고, 요청 200건을 서버들에 번갈아 동시에 보낸 뒤, 결과를 표에 기록한다.
     */
    private Outcome experiment(String strategy, Class<? extends StockDecreaser> type, int serverCount,
                               Contention contention, Store store, Supplier<String> note) throws InterruptedException {
        Outcome outcome = run(type, serverCount, contention, store);
        report.add(strategy, serverCount + "대", contention.label, REQUESTS, outcome.success(), outcome.remaining(),
                outcome.consistent() ? "정확" : "깨짐", outcome.elapsedMillis(), note.get());
        return outcome;
    }

    private Outcome run(Class<? extends StockDecreaser> type, int serverCount, Contention contention, Store store)
            throws InterruptedException {
        resetData(contention, store);
        List<? extends StockDecreaser> decreasers = servers.beans(type, serverCount);
        AtomicInteger success = new AtomicInteger();

        long elapsedMillis = ConcurrentRunner.run(REQUESTS, index -> {
            StockDecreaser server = decreasers.get(index % serverCount); // 요청을 서버에 번갈아 보낸다
            if (server.decrease(contention.productFor(index), 1)) {
                success.incrementAndGet();
            }
        });

        return new Outcome(success.get(), remaining(contention, store), elapsedMillis);
    }

    private void resetData(Contention contention, Store store) {
        servers.jdbc().update("DELETE FROM stock");
        servers.jdbc().batchUpdate("INSERT INTO stock (product_id, quantity, version) VALUES (?, ?, 0)",
                IntStream.rangeClosed(1, contention.products)
                        .mapToObj(productId -> new Object[]{productId, contention.stockPerProduct()})
                        .toList());
        servers.flushRedis();
        servers.beans(OptimisticLockStockFacade.class).forEach(OptimisticLockStockFacade::resetRetries);
        servers.beans(RedisSpinLock.class).forEach(RedisSpinLock::resetAttempts);

        if (store == Store.REDIS) {
            RedisLuaStockService redisStock = servers.bean(RedisLuaStockService.class);
            IntStream.rangeClosed(1, contention.products)
                    .forEach(productId -> redisStock.initialize(productId, contention.stockPerProduct()));
        }
    }

    private int remaining(Contention contention, Store store) {
        if (store == Store.REDIS) {
            RedisLuaStockService redisStock = servers.bean(RedisLuaStockService.class);
            return IntStream.rangeClosed(1, contention.products).map(redisStock::remaining).sum();
        }
        Integer sum = servers.jdbc().queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM stock", Integer.class);
        return sum == null ? 0 : sum;
    }

    /** JIT 컴파일, 커넥션 풀, Redis 연결을 미리 데워서 첫 번째 실험만 느리게 나오는 것을 막는다 (기록하지 않음) */
    private void warmUp() throws InterruptedException {
        List<Class<? extends StockDecreaser>> strategies = List.of(
                StockService.class, PessimisticLockStockService.class, OptimisticLockStockFacade.class,
                ConditionalUpdateStockService.class, NamedLockStockFacade.class, RedisSpinLockStockFacade.class,
                RedissonLockStockFacade.class);
        for (Class<? extends StockDecreaser> strategy : strategies) {
            run(strategy, 2, Contention.LOW, Store.MYSQL);
        }
        run(RedisLuaStockService.class, 2, Contention.LOW, Store.REDIS);
    }

    private static <T> long sum(List<T> beans, ToLongFunction<T> metric) {
        return beans.stream().mapToLong(metric).sum();
    }

    private static void assertSoldOut(Outcome outcome) {
        assertThat(outcome.success()).as("성공 건수").isEqualTo(TOTAL_STOCK);
        assertThat(outcome.remaining()).as("남은 재고").isZero();
    }

    private static void assertBroken(Outcome outcome) {
        assertThat(outcome.consistent())
                .as("정합성이 깨질 것으로 기대했다 (성공 %d건, 남은 재고 %d)", outcome.success(), outcome.remaining())
                .isFalse();
    }
}
