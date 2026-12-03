# concurrent: Java 동시성 제어 학습 프로젝트

재고 차감, 선착순 쿠폰 발급, 결제 멱등성 처리라는 세 가지 시나리오에서 race condition을 직접 재현하고, Java 동시성 도구(`synchronized`, `ReentrantLock`, `AtomicInteger` CAS, `ConcurrentHashMap`, `BlockingQueue`)로 각각 어떻게 막는지 테스트 코드로 비교한 학습용 프로젝트입니다.

> **검증 범위: 단일 JVM(프로세스 하나) 안의 스레드 간 동시성까지입니다.** 서버를 여러 대 띄우는 멀티 인스턴스 환경은 아직 다루지 않습니다. 자세한 내용은 [검증 범위와 한계](#검증-범위와-한계)에 있습니다.

## 기술 스택

| 구분 | 버전 |
|---|---|
| Java | 21 (Gradle toolchain) |
| Spring Boot | 3.5.7 (`spring-boot-starter`만 사용, 웹·DB 없음) |
| 테스트 | JUnit 5 |
| 빌드 | Gradle 8.14.3 (wrapper 포함) |

모든 예제는 스프링 컨테이너 없이 `new`로 객체를 만들어 순수 Java로 테스트합니다. 서비스 클래스에 `@Service`, `@Repository`가 붙어 있지만 테스트에서는 쓰지 않습니다.

## 실행 방법

JDK 21이 필요합니다. Gradle toolchain이 로컬에 설치된 JDK 21을 찾아 씁니다.

```bash
# 전체 테스트
./gradlew test

# 시나리오별 실행
./gradlew test --tests "hyujik.concurrent.ProductTest"
./gradlew test --tests "hyujik.concurrent.RaceTest"

# 테스트 하나만 실행
./gradlew test --tests "hyujik.concurrent.RaceTest.async_멱등성_테스트"
```

> 지금은 `./gradlew test`를 실행하면 실패하는 테스트가 있어 빌드가 실패합니다. 이유는 [현재 테스트 상태](#현재-테스트-상태)에 정리했습니다.

## 프로젝트 구조

학습용 코드라서 도메인·서비스 클래스도 모두 `src/test`에 있습니다. `src/main`에는 Spring Boot 기본 진입점만 있습니다.

```
src/test/java/hyujik/concurrent
├── ConcurrencyTestHelper.java      # N개 스레드를 동시에 출발시키는 테스트 하네스
├── ProductTest.java                # 시나리오 1, 2: 재고 차감 · 쿠폰 발급
├── RaceTest.java                   # 시나리오 3: 결제 멱등성
├── Coupon.java                     # AtomicInteger CAS로 수량 차감
├── CouponManager.java              # 쿠폰 종류별 보관 (ConcurrentHashMap)
├── product/
│   ├── Product.java                # 동시성 제어 없음 (race condition 재현용)
│   ├── SynchronizedProduct.java    # synchronized
│   ├── LockProduct.java            # ReentrantLock(fair) + tryLock 타임아웃
│   └── AtomicProduct.java          # AtomicInteger CAS 재시도 루프
├── payment/                        # Payment, 요청/응답 객체, 메모리 저장소(ConcurrentHashMap)
└── service/
    ├── PaymentService.java                    # containsKey → put (보호 없음)
    ├── SynchronizedPaymentService.java        # synchronized 메서드
    ├── LockPaymentService.java                # ReentrantLock
    ├── AtomicPaymentService.java              # ConcurrentHashMap.computeIfAbsent
    ├── ConcurrentHashMapPaymentService.java   # ConcurrentHashMap.compute
    └── AsyncPaymentService.java               # BlockingQueue + 워커 스레드 5개
```

## 테스트 하네스: `ConcurrencyTestHelper`

`executeConcurrently(threadCount, task)`는 `CountDownLatch` 세 개로 스레드들을 최대한 같은 순간에 출발시킵니다.

1. `readyLatch`: 모든 스레드가 준비될 때까지 메인 스레드가 기다립니다.
2. `startLatch`: 메인 스레드가 신호를 주면 모든 스레드가 동시에 `task`를 실행합니다.
3. `doneLatch`: 모든 스레드가 끝날 때까지 기다린 뒤 검증 단계로 넘어갑니다.

스레드를 만드는 대로 바로 실행하면 먼저 시작한 스레드가 작업을 끝내 버려서 경쟁이 잘 일어나지 않습니다. 출발선을 맞춰야 race condition이 재현됩니다. 또 `countDown()` 이전의 동작은 `await()` 이후의 동작보다 먼저 일어남(happens-before)이 보장되므로, 메인 스레드가 작업 스레드들이 쓴 값을 읽을 때 가시성 문제가 없습니다.

## 시나리오

### 1. 한정판 재고 차감 (`ProductTest`)

재고 100개인 상품을 100개 스레드가 동시에 1개씩 구매합니다. 재고 검사(`stock >= quantity`)와 차감(`stock -= quantity`) 사이에 처리 시간을 흉내 내는 `Thread.sleep(1)`이 있어 경쟁 구간이 넓습니다.

| 구현 | 방식 | 결과 |
|---|---|---|
| `Product` | 제어 없음 | 갱신 손실(lost update)로 재고가 0까지 줄지 않음 |
| `SynchronizedProduct` | `synchronized` 메서드 | 100건 성공, 재고 0 |
| `LockProduct` | `ReentrantLock(true)` + `tryLock(2초)` | 100건 성공, 재고 0 |
| `AtomicProduct` | `compareAndSet` 재시도 루프 | 100건 성공, 재고 0 |

### 2. 선착순 쿠폰 발급 (`ProductTest`)

`CouponManager`가 쿠폰 여러 종류를 `ConcurrentHashMap`에 보관하고, 각 `Coupon`은 남은 수량을 `AtomicInteger` CAS로 차감합니다. 수량 100개인 쿠폰에 150개 스레드가 몰려도 정확히 100건만 발급되고 나머지 50건은 실패합니다.

### 3. 결제 멱등성 (`RaceTest`)

같은 멱등성 키(idempotency key)로 결제 요청이 여러 번 들어와도 결제는 한 번만 일어나야 합니다.

| 서비스 | 방식 | 결과 |
|---|---|---|
| `PaymentService` | `containsKey`로 확인한 뒤 `put` | 순차 요청 2회만 테스트함. 확인과 저장이 분리돼 있어(check-then-act) 동시 요청에는 안전하지 않음 |
| `SynchronizedPaymentService` | 메서드 전체 `synchronized` | 같은 키 동시 10건 → 1건 처리 |
| `LockPaymentService` | `ReentrantLock` 하나로 전체 보호 | 같은 키 동시 10건 → 1건 처리 |
| `AtomicPaymentService` | `computeIfAbsent`로 키 단위 원자적 처리 | 같은 키 동시 10건 → 1건 처리 |
| `ConcurrentHashMapPaymentService` | `compute`로 키 단위 원자적 처리 | 키 3개에 동시 30건 → 키당 1건 |
| `AsyncPaymentService` | `BlockingQueue` + 워커 5개 | **중복 결제 발생 (테스트 실패)** |

`AsyncPaymentService`는 요청을 큐에 넣는 쪽과 큐에서 꺼내 처리하는 워커 쪽 모두 `containsKey`로 확인한 뒤 처리합니다. 같은 키의 작업이 큐에 여러 개 쌓이면 워커 5개가 동시에 "아직 처리되지 않음"으로 판단해 각자 결제를 만듭니다.

## 기법 비교

| 기법 | 보호 단위 | 장점 | 주의할 점 |
|---|---|---|---|
| `synchronized` | 객체 모니터 | 문법이 단순하고 해제를 빠뜨릴 일이 없음 | 타임아웃·공정성 설정 불가. 메서드 전체에 걸면 키가 다른 요청도 줄을 섬 |
| `ReentrantLock` | 락 객체 | `tryLock` 타임아웃, 공정성 모드, 조건 변수 | `finally`에서 `unlock()` 필수. 공정성 모드는 처리량이 떨어짐 |
| `AtomicInteger` (CAS) | 변수 하나 | 락 없이 빠름 | 변수 하나만 보호함. 경쟁이 심하면 재시도 루프가 CPU를 씀 |
| `ConcurrentHashMap.compute*` | 키(버킷) | 키가 다르면 병렬로 처리 | 매핑 함수가 도는 동안 그 버킷이 잠기므로 외부 API·DB 호출처럼 느린 작업을 넣으면 안 됨. `containsKey` → `put`처럼 나눠 호출하면 원자성이 깨짐 |
| `BlockingQueue` + 워커 | 큐 | 요청 수신과 처리를 분리해 부하를 완충 | 워커가 여러 개면 같은 키를 동시에 처리할 수 있음. 키 기준으로 워커를 고정하거나 처리 로직을 원자적으로 만들어야 함 |

## 현재 테스트 상태

`./gradlew test` 기준 12개 중 1~2개가 실패합니다.

| 테스트 | 상태 | 원인 |
|---|---|---|
| `RaceTest.async_멱등성_테스트` | 대부분 실패 | `AsyncPaymentService` 워커 간 check-then-act 경쟁 (위 설명 참고). 코드에 `// 실패 테스트` 주석이 달려 있음 |
| `RaceTest.concurrentHashMap_멱등성_테스트` | 간헐적 실패 | 서비스 문제가 아니라 `Payment` ID를 `System.nanoTime()`으로 만들기 때문. 서로 다른 두 결제가 같은 값을 받으면 저장소(`Map<Long, Payment>`)에서 하나가 덮어써져 건수가 3이 아니라 2가 됨 |

반대 방향도 위험합니다. 중복 결제 두 건이 같은 ID를 받으면 한 건으로 저장돼 버그가 가려집니다. 동시성 검증에 쓰는 ID는 `AtomicLong` 시퀀스처럼 유일성이 보장되는 방식으로 만들어야 합니다.

## 검증 범위와 한계

### 단일 JVM 안에서만 유효

이 프로젝트의 도구는 모두 **JVM 프로세스 하나의 메모리** 안에서만 동작합니다. 같은 코드로 서버를 2대 이상 띄우면 이렇게 됩니다.

- `synchronized`, `ReentrantLock`은 서버마다 따로 있어서 다른 서버의 스레드를 막지 못합니다.
- `AtomicInteger` 재고와 `ConcurrentHashMap` 멱등성 캐시도 서버마다 따로 있습니다. 같은 키 요청이 다른 서버로 가면 중복 처리되고, 서버를 재시작하면 내용이 사라집니다.

멀티 인스턴스 환경에서는 모든 서버가 함께 보는 저장소에서 원자성을 보장해야 합니다.

| 문제 | 방법 |
|---|---|
| 재고 차감 | 조건부 UPDATE(`UPDATE product SET stock = stock - ? WHERE id = ? AND stock >= ?` 실행 후 영향받은 행 수 확인), 비관적 락(`SELECT ... FOR UPDATE`), 낙관적 락(`@Version` + 재시도), Redis `DECR`·Lua 스크립트 |
| 멱등성 | 멱등성 키 컬럼에 UNIQUE 제약을 걸고 처리 전에 먼저 INSERT, Redis `SET key value NX PX <ttl>` |
| 여러 단계를 묶은 임계 구역 | Redis 분산 락(Redisson `RLock` 등) |

### 테스트 방법의 한계

- 동시성 버그는 확률적으로 나타납니다. 한 번 통과했다고 안전하다는 뜻이 아닙니다.
- 재고 테스트는 요청 수와 재고가 같아서(100 = 100) "검사와 차감이 따로 원자적인" 잘못된 구현도 통과시킵니다. 요청 수가 재고보다 많은 경우를 함께 검증해야 합니다.
- `ConcurrencyTestHelper`는 작업 안에서 던져진 예외를 밖으로 전달하지 않고, 대기에 타임아웃이 없어 교착 상태가 생기면 테스트가 끝나지 않습니다.

## 다음 단계

- [ ] 요청 수 > 재고인 경계 테스트 추가. `재고 >= 0`, `성공 수 + 남은 재고 == 초기 재고` 불변식 검증
- [ ] 멱등성 테스트에서 모든 호출자가 같은 `paymentId`를 받았는지 검증
- [ ] `ConcurrencyTestHelper`가 작업 내부 예외를 모아 다시 던지고, 대기에 타임아웃 두기
- [ ] `Payment` ID를 `AtomicLong` 시퀀스로 교체
- [ ] `AsyncPaymentService` 수정 (`computeIfAbsent` 사용 또는 키 해시 기준으로 워커 고정)
- [ ] `@RepeatedTest`로 반복 실행, JVM 메모리 모델 수준 검증은 jcstress로
- [ ] Testcontainers(MySQL, Redis) + 애플리케이션 인스턴스 2개로 멀티 인스턴스 시나리오 재현
