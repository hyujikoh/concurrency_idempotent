-- 재고: 상품당 한 행. version 컬럼은 낙관적 락 실험(VersionedStock)에서만 쓴다
CREATE TABLE IF NOT EXISTS stock
(
    product_id BIGINT PRIMARY KEY,
    quantity   INT    NOT NULL,
    version    BIGINT NOT NULL DEFAULT 0
);

-- 결제: idempotency_key에 UNIQUE를 걸지 않았다. "조회 후 저장" 방식이 중복 결제를 만드는 것을 재현하기 위해서다
CREATE TABLE IF NOT EXISTS payment
(
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    idempotency_key VARCHAR(100) NOT NULL,
    user_id         VARCHAR(100) NOT NULL,
    amount          INT          NOT NULL,
    created_at      DATETIME(6)  NOT NULL,
    INDEX idx_payment_idempotency_key (idempotency_key)
);

-- 멱등성 기록: PRIMARY KEY(유일성)가 같은 키의 동시 요청 중 하나만 INSERT에 성공하게 만든다
CREATE TABLE IF NOT EXISTS idempotency_record
(
    idempotency_key VARCHAR(100) PRIMARY KEY,
    status          VARCHAR(20) NOT NULL, -- IN_PROGRESS, COMPLETED
    payment_id      BIGINT      NULL,
    created_at      DATETIME(6) NOT NULL
);
