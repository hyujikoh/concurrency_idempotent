package hyujik.concurrent.infra;

import hyujik.concurrent.infra.payment.CheckThenInsertIdempotencyService;
import hyujik.concurrent.infra.payment.IdempotentPaymentService;
import hyujik.concurrent.infra.payment.JvmCacheIdempotencyService;
import hyujik.concurrent.infra.payment.PaymentCommand;
import hyujik.concurrent.infra.payment.PaymentRepository;
import hyujik.concurrent.infra.payment.PaymentResult;
import hyujik.concurrent.infra.payment.PaymentResult.Completed;
import hyujik.concurrent.infra.payment.PaymentResult.InProgress;
import hyujik.concurrent.infra.payment.RedisSetNxIdempotencyService;
import hyujik.concurrent.infra.payment.UniqueKeyIdempotencyService;
import hyujik.concurrent.infra.support.AppInstances;
import hyujik.concurrent.infra.support.ConcurrentRunner;
import hyujik.concurrent.infra.support.ExperimentReport;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * 시나리오 6. MySQL · Redis 결제 멱등성 실험
 *
 * <p>같은 멱등성 키로 결제 요청 100건을 서버 2대에 번갈아 동시에 보낸다. (사용자가 결제 버튼을 연타하거나, 네트워크 재시도가 겹친 상황)
 * 결제는 정확히 1건이어야 하고, 완료 응답을 받은 호출자는 모두 같은 paymentId를 받아야 한다.
 * 모든 요청이 끝난 뒤 같은 키로 다시 요청하면 기존 결제 결과를 돌려받아야 한다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PaymentIdempotencyExperimentTest {

    private static final int REQUESTS = 100;
    private static final PaymentCommand COMMAND = new PaymentCommand("user-1", 10_000);

    record Outcome(long payments, Set<Long> completedIds, long inProgress, PaymentResult followUp, long elapsedMillis) {

        /** 결제 1건, 완료 응답은 모두 같은 ID, 나중에 다시 요청하면 그 ID를 돌려받는다 */
        boolean correct() {
            return payments == 1
                    && completedIds.size() <= 1
                    && followUp instanceof Completed(long paymentId)
                    && (completedIds.isEmpty() || completedIds.contains(paymentId));
        }
    }

    private final ExperimentReport report = new ExperimentReport("결제 멱등성 실험 (Java)",
            "전략", "서버", "요청", "실제 결제", "완료 응답의 paymentId 종류", "처리 중 응답", "정확", "소요(ms)");

    private AppInstances servers;

    @BeforeAll
    void startServers() throws InterruptedException {
        servers = AppInstances.start(2);
        for (Class<? extends IdempotentPaymentService> strategy : List.of(JvmCacheIdempotencyService.class,
                CheckThenInsertIdempotencyService.class, UniqueKeyIdempotencyService.class,
                RedisSetNxIdempotencyService.class)) {
            run(strategy, 2); // 워밍업 (기록하지 않음)
        }
    }

    @AfterAll
    void stopServers() {
        servers.close();
        report.writeTo("java-payment");
    }

    @Test
    @Order(1)
    @DisplayName("JVM 메모리 캐시(computeIfAbsent): 서버 1대에서는 결제 1건")
    void jvmCacheOnOneServer() throws InterruptedException {
        Outcome outcome = experiment("JVM 메모리 캐시", JvmCacheIdempotencyService.class, 1);
        assertThat(outcome.correct()).as("결과: %s", outcome).isTrue();
    }

    @Test
    @Order(2)
    @DisplayName("JVM 메모리 캐시(computeIfAbsent): 서버 2대에서는 서버마다 한 번씩, 결제 2건")
    void jvmCacheOnTwoServers() throws InterruptedException {
        Outcome outcome = experiment("JVM 메모리 캐시", JvmCacheIdempotencyService.class, 2);
        assertThat(outcome.payments()).as("서버마다 캐시가 따로 있어 서버 수만큼 결제된다").isEqualTo(2);
    }

    @Test
    @Order(3)
    @DisplayName("조회 후 저장: 조회와 저장 사이에 다른 요청이 끼어들어 중복 결제가 생긴다")
    void checkThenInsert() throws InterruptedException {
        Outcome outcome = experiment("DB 조회 후 저장", CheckThenInsertIdempotencyService.class, 2);
        assertThat(outcome.payments()).as("중복 결제가 생길 것으로 기대했다").isGreaterThan(1);
    }

    @Test
    @Order(4)
    @DisplayName("DB 유일성 제약(INSERT 먼저): 서버 2대에서도 결제 1건")
    void uniqueKey() throws InterruptedException {
        Outcome outcome = experiment("DB 유일성 제약", UniqueKeyIdempotencyService.class, 2);
        assertThat(outcome.correct()).as("결과: %s", outcome).isTrue();
    }

    @Test
    @Order(5)
    @DisplayName("Redis SET NX: 서버 2대에서도 결제 1건")
    void redisSetNx() throws InterruptedException {
        Outcome outcome = experiment("Redis SET NX", RedisSetNxIdempotencyService.class, 2);
        assertThat(outcome.correct()).as("결과: %s", outcome).isTrue();
    }

    private Outcome experiment(String strategy, Class<? extends IdempotentPaymentService> type, int serverCount)
            throws InterruptedException {
        Outcome outcome = run(type, serverCount);
        report.add(strategy, serverCount + "대", REQUESTS, outcome.payments() + "건", outcome.completedIds().size(),
                outcome.inProgress(), outcome.correct() ? "정확" : "중복 결제", outcome.elapsedMillis());
        return outcome;
    }

    private Outcome run(Class<? extends IdempotentPaymentService> type, int serverCount) throws InterruptedException {
        resetData();
        String idempotencyKey = "order-" + UUID.randomUUID();
        List<? extends IdempotentPaymentService> services = servers.beans(type, serverCount);
        Queue<PaymentResult> results = new ConcurrentLinkedQueue<>();

        long elapsedMillis = ConcurrentRunner.run(REQUESTS,
                index -> results.add(services.get(index % serverCount).pay(idempotencyKey, COMMAND)));

        PaymentResult followUp = services.getFirst().pay(idempotencyKey, COMMAND); // 모두 끝난 뒤 다시 요청
        Set<Long> completedIds = results.stream()
                .filter(Completed.class::isInstance)
                .map(result -> ((Completed) result).paymentId())
                .collect(Collectors.toSet());
        long inProgress = results.stream().filter(InProgress.class::isInstance).count();
        long payments = servers.bean(PaymentRepository.class).countByIdempotencyKey(idempotencyKey);

        return new Outcome(payments, completedIds, inProgress, followUp, elapsedMillis);
    }

    private void resetData() {
        servers.jdbc().update("DELETE FROM payment");
        servers.jdbc().update("DELETE FROM idempotency_record");
        servers.flushRedis();
    }
}
