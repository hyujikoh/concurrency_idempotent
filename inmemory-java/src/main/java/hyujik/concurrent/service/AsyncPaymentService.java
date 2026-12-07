package hyujik.concurrent.service;

import hyujik.concurrent.payment.*;
import java.util.Map;
import java.util.concurrent.*;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
public class AsyncPaymentService {

    private final BlockingQueue<PaymentTask> paymentQueue
            = new LinkedBlockingQueue<>(100);

    private final ExecutorService executor = Executors.newFixedThreadPool(5);
    private final Map<String, PaymentResponse> processedRequests
            = new ConcurrentHashMap<>();

    private final PaymentRepository paymentRepository;

    public AsyncPaymentService(PaymentRepository paymentRepository) {
        this.paymentRepository = paymentRepository;

        // 백그라운드 처리 시작
        for (int i = 0; i < 5; i++) {
            executor.submit(this::processPayments);
        }
    }

    // 클라이언트 요청 (빠르게 반환)
    public CompletableFuture<PaymentResponse> pay(
            PaymentRequest request,
            String idempotencyKey
    ) throws InterruptedException {

        // 이미 처리된 요청이면 즉시 반환
        if (processedRequests.containsKey(idempotencyKey)) {
            return CompletableFuture.completedFuture(
                    processedRequests.get(idempotencyKey)
            );
        }

        // 큐에 넣고 즉시 반환
        PaymentTask task = new PaymentTask(request, idempotencyKey);
        paymentQueue.put(task);

        return task.getFuture();
    }

    // 백그라운드 처리
    private void processPayments() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                PaymentTask task = paymentQueue.take();
                process(task);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void process(PaymentTask task) {
        try {
            // 수정 전: 워커 5개가 각자 containsKey로 확인한 뒤 결제를 만들어 같은 키가 중복 결제됐다.
            // 수정 후: computeIfAbsent로 "확인 + 결제 + 저장"을 키 단위로 원자적으로 묶는다.
            PaymentResponse response = processedRequests.computeIfAbsent(task.getIdempotencyKey(), key -> {
                PaymentGateway.approve(); // 외부 PG 승인 (1ms)
                Payment payment = Payment.create(
                        task.getRequest().getAmount(),
                        task.getRequest().getUserId()
                );
                paymentRepository.save(payment);
                return PaymentResponse.from(payment);
            });
            task.complete(response);
        } catch (RuntimeException e) {
            task.completeExceptionally(e); // 실패해도 호출자가 무한정 기다리지 않게
        }
    }

    public void shutdown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(5, TimeUnit.SECONDS);
    }
}
