package hyujik.concurrent.service;

import hyujik.concurrent.payment.*;
import java.util.Map;
import java.util.concurrent.*;

import org.springframework.stereotype.Service;

/**
 * @author hyunjikoh
 * @since 2025. 11. 7.
 */
@Service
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

                if (!processedRequests.containsKey(task.getIdempotencyKey())) {
                    Payment payment = Payment.create(
                            task.getRequest().getAmount(),
                            task.getRequest().getUserId()
                    );

                    paymentRepository.save(payment);

                    PaymentResponse response = PaymentResponse.from(payment);
                    processedRequests.put(task.getIdempotencyKey(), response);
                    task.complete(response);
                } else {
                    task.complete(processedRequests.get(task.getIdempotencyKey()));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public void shutdown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(5, TimeUnit.SECONDS);
    }
}
