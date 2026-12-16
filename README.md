# 동시성 제어 실험: 재고 차감과 결제 멱등성

요청이 동시에 몰리면 재고가 초과 판매되거나 같은 결제가 두 번 될 수 있습니다. 이 프로젝트는 그런 문제를 직접 재현하고, Java · Kotlin · MySQL · Redis가 제공하는 여러 방법으로 막아 보는 실험 프로젝트입니다. 요청을 처리하는 스레드를 Java 21 가상 스레드로 바꿨을 때 달라지는 점도 실험했습니다. 실험 결과를 근거로 **어떤 요구사항에 어떤 방법이 맞는지** 정리했습니다.

- 실험 66개 (단일 JVM 31개, MySQL · Redis 환경 35개). 1 ~ 4단계는 Java와 Kotlin으로 같은 실험을 각각 구현
- 가상 스레드 고정 실험은 JDK 21과 JDK 25에서 각각 실행해 비교
- 실패하는 방법도 테스트로 남겨, 왜 실패하는지 재현할 수 있게 했습니다

## 목차

1. [한눈에 보기](#1-한눈에-보기)
2. [왜 만들었나](#2-왜-만들었나)
3. [용어 정리](#3-용어-정리)
4. [진행 과정](#4-진행-과정)
5. [실험 방법](#5-실험-방법)
6. [실험 결과](#6-실험-결과)
7. [요구사항별 선택 가이드](#7-요구사항별-선택-가이드)
8. [테스트별 시퀀스 다이어그램](#8-테스트별-시퀀스-다이어그램)
9. [실행 방법](#9-실행-방법)
10. [프로젝트 구조](#10-프로젝트-구조)
11. [한계와 다음 단계](#11-한계와-다음-단계)

## 1. 한눈에 보기

- **서버가 1대라면** Java · Kotlin이 제공하는 도구(`synchronized`, `ReentrantLock`, `AtomicInteger`, `ConcurrentHashMap.computeIfAbsent`, 코루틴 `Mutex`)로 충분히 막을 수 있습니다.
- **서버가 2대 이상이 되면** 위 도구는 모두 깨집니다. 락과 메모리가 서버마다 따로 있기 때문입니다. 모든 서버가 함께 보는 MySQL이나 Redis에서 원자성을 보장해야 합니다.
- 실험해 보니 **가장 단순하고 강한 방법은 DB에 맡기는 것**이었습니다. 재고는 조건부 UPDATE, 결제 중복 방지는 DB 유일성 제약으로 충분했습니다. 분산 락은 DB 밖의 작업까지 한 번에 하나만 실행해야 할 때 씁니다.
- **가상 스레드로 바꿀 때는 두 가지를 확인해야 합니다.** 첫째, JDK 21에서는 `synchronized` 안에서 I/O를 기다리면 가상 스레드가 OS 스레드를 붙잡아(고정), 락과 상관없는 요청까지 약 0.4초 밀렸습니다. JDK 25에서는 1ms였습니다. 둘째, 스레드 수 제한이 사라져 요청 1,000건이 한꺼번에 커넥션 풀로 몰렸고, 58%가 커넥션 대기 시간을 넘겨 실패했습니다. DB 앞에 세마포어를 두니 모두 성공했습니다.

| 요구사항 | 추천 | 근거 (실험 결과) |
|---|---|---|
| 재고처럼 숫자 하나를 조건에 맞을 때만 차감 | 조건부 UPDATE | 정확, 고경합 약 0.2초로 DB 방식 중 가장 빠른 편, 코드가 가장 단순 |
| 결제 · 주문 중복 방지 | DB 유일성 제약 (트래픽이 크면 앞단에 Redis SET NX) | 같은 키 100건 → 결제 1건 |
| 충돌이 드문 수정 | 낙관적 락 | 저경합에서 재시도가 상품당 약 1회 |
| 선착순처럼 한 곳에 몰리는 트래픽 | Redis Lua 원자 차감 | 200건 약 4ms (DB 반영은 따로 설계) |
| DB 밖 작업(외부 API 등)까지 한 번에 하나만 | Redisson 분산 락 | 정확, 락이 풀리면 알림을 받아 반복 요청이 없음 |
| 요청 처리를 가상 스레드로 | JDK 24 이상 + DB 앞에 세마포어 | 상관없는 요청 405ms(JDK 21) → 1ms(JDK 25), 커넥션 대기 타임아웃 580건 → 0건 |

자세한 내용은 [7. 요구사항별 선택 가이드](#7-요구사항별-선택-가이드)에 있습니다.

## 2. 왜 만들었나

### 풀려는 문제

재고가 1개 남은 한정판 운동화를 두 사람이 동시에 주문한다고 해 보겠습니다.

1. 주문 A가 재고를 확인합니다. 1개 있습니다.
2. 주문 B도 재고를 확인합니다. A가 아직 차감하기 전이라 1개 있습니다.
3. A가 재고를 1 줄이고, B도 재고를 1 줄입니다.
4. 두 사람 모두 주문에 성공했고, 재고는 -1이 됩니다. **초과 판매**입니다.

결제도 같습니다. 사용자가 결제 버튼을 두 번 누르거나 네트워크 문제로 같은 요청이 다시 오면, 두 요청이 동시에 "아직 결제 안 됨"을 확인하고 각자 결제해 **중복 결제**가 생깁니다.

이런 문제는 평소에는 잘 드러나지 않고, 요청이 몰리는 순간(선착순 이벤트, 결제 버튼 연타)에만 나타납니다. 그래서 "테스트를 한 번 통과했다"는 것만으로는 안전하다고 말할 수 없습니다.

### 이 프로젝트의 질문

1. 서버 1대 안에서는 어떤 방법으로 막을 수 있고, 각각 무엇이 다른가?
2. 서버가 여러 대가 되면 무엇이 깨지고, MySQL · Redis로는 어떻게 막는가?
3. 요청을 처리하는 스레드를 Java 21 가상 스레드로 바꾸면 무엇을 조심해야 하는가?
4. 그래서 **요구사항별로 어떤 방법을 고르는 것이 타당한가?** 실험 결과로 근거를 남긴다.

## 3. 용어 정리

| 용어 | 뜻 |
|---|---|
| 동시성 문제 (race condition) | 여러 요청이 같은 데이터를 동시에 읽고 고칠 때, 실행 순서에 따라 결과가 틀어지는 문제 |
| 갱신 손실 (lost update) | 두 요청이 같은 값(재고 100)을 읽고 각자 99로 써서, 두 번 차감했는데 한 번만 반영되는 현상 |
| 확인 후 실행 (check-then-act) | "재고가 있나 확인"과 "차감"처럼 두 단계로 나뉜 코드. 그 사이에 다른 요청이 끼어들 수 있다 |
| 원자적 (atomic) | 중간에 다른 요청이 끼어들 수 없이 한 번에 실행되는 것 |
| 락 (lock) | 한 번에 한 요청만 들어가도록 줄을 세우는 장치 |
| 멱등성 (idempotency) | 같은 요청을 여러 번 보내도 결과가 한 번 보낸 것과 같은 성질. 결제에서는 "같은 주문 번호(멱등성 키)로 몇 번을 요청해도 결제는 1번" |
| 멀티 인스턴스 | 같은 애플리케이션을 서버 여러 대에 띄운 것. 이 프로젝트에서는 "서버 2대"라고 부른다 |
| 경합 (contention) | 여러 요청이 같은 데이터를 동시에 원하는 정도. 고경합은 한 상품에 몰림, 저경합은 여러 상품에 흩어짐 |
| 가상 스레드 (virtual thread) | Java 21에 정식으로 들어온 가벼운 스레드. 요청마다 하나씩 만들어도 될 만큼 싸다. I/O를 기다리는 동안 OS 스레드를 다른 가상 스레드에 넘겨준다 |
| 캐리어 스레드 (carrier thread) | 가상 스레드를 실제로 실행하는 OS 스레드. 기본값은 CPU 코어 수만큼 |
| 고정 (pinning) | 가상 스레드가 기다리는 동안에도 캐리어 스레드를 놓지 못하는 현상. JDK 21 ~ 23에서는 `synchronized` 안에서 기다릴 때 생긴다 |
| 벌크헤드 (bulkhead) | 한 자원(여기서는 DB)에 동시에 들어가는 요청 수를 제한하고, 넘치는 요청은 앞에서 기다리게 하는 장치. 여기서는 세마포어로 만들었다 |

## 4. 진행 과정

```mermaid
flowchart LR
    S1["1단계<br/>단일 JVM · Java"] --> S2["2단계<br/>단일 JVM · Kotlin + 코루틴"]
    S2 --> S3["3단계<br/>서버 2대 + MySQL · Redis<br/>Java"]
    S3 --> S4["4단계<br/>서버 2대 + MySQL · Redis<br/>Kotlin"]
    S4 --> S5["5단계<br/>가상 스레드<br/>JDK 21 · 25"]
    S5 --> G["요구사항별<br/>선택 가이드"]
```

| 단계 | 모듈 | 질문 | 한 일 | 알게 된 것 |
|---|---|---|---|---|
| 1 | `inmemory-java` | 한 JVM 안에서 Java 도구로 막을 수 있나? | 재고 · 쿠폰 · 결제를 `synchronized`, `ReentrantLock`, `AtomicInteger`, `ConcurrentHashMap`, `BlockingQueue`로 구현 | 서버 1대에서는 모두 막을 수 있다. 단, 테스트를 제대로 짜야 그 사실이 확인된다 |
| 2 | `inmemory-kotlin` | Kotlin과 코루틴에서는 무엇이 달라지나? | 1단계를 Kotlin으로 옮기고 코루틴 실험 추가 | `getOrPut`은 원자적이지 않다. 코루틴에서는 스레드 락 대신 `Mutex`를 써야 한다 |
| 3 | `infra-java` | 서버가 2대가 되면? MySQL · Redis로 어떻게 막나? | 서버 2대 + MySQL · Redis 환경에서 재고 전략 11가지, 멱등성 전략 4가지 실험 | JVM 도구는 서버 2대에서 깨진다. 조건부 UPDATE와 DB 유일성 제약이 가장 단순하고 강하다 |
| 4 | `infra-kotlin` | Kotlin으로 옮겨도 결과가 같은가? | 3단계를 Kotlin으로 구현 | 결과가 같다. 언어보다 "어디에서 원자성을 보장하느냐"가 결과를 정한다 |
| 5 | `inmemory-java`, `infra-java` | 요청 처리 스레드를 가상 스레드로 바꾸면? | `synchronized`와 `ReentrantLock`을 JDK 21 · 25에서 비교. DB 요청 1,000건을 플랫폼 스레드 200개와 가상 스레드로 처리 | JDK 21에서는 `synchronized` 안의 I/O가 상관없는 요청까지 멈춘다(JDK 24에서 해결). 가상 스레드는 스레드 수 제한을 없애므로 DB 앞에서 동시 실행 수를 따로 제한해야 한다 |

5단계는 Java로만 실험했습니다. 가상 스레드는 JVM 기능이라 Kotlin에서도 같게 동작하고, 같은 성격의 현상(`synchronized`가 스레드를 붙잡음)은 2단계 코루틴 실험에서 이미 확인했습니다.

### 1단계에서 검증 방법부터 고친 이야기

처음 만든 테스트는 대부분 통과했지만, 따져 보니 "잘못된 구현도 통과하는" 테스트가 섞여 있었습니다. 기능을 늘리기 전에 검증 방법부터 고쳤습니다.

| 문제 | 증거 (수정 전 측정) | 수정 |
|---|---|---|
| 요청 수와 재고가 같아서(100 = 100) 모든 요청이 재고 검사를 통과해도 결과가 맞게 나옴 | "검사와 차감을 따로 하는" 잘못된 구현이 200회 중 200회 통과 | 요청 150건 / 재고 100개로 바꾸고, `남은 재고 ≥ 0`, `성공 수 + 남은 재고 = 초기 재고`를 함께 확인 |
| 테스트 헬퍼가 작업 안의 예외를 삼키고, 끝없이 기다림 | 모든 작업이 예외를 던져도 헬퍼는 정상 종료 | 예외를 모아 다시 던지고, 30초가 지나면 실패 처리 |
| 결제 ID를 `System.nanoTime()`으로 만듦 | 서로 다른 결제가 같은 ID를 받아 저장소에서 덮어써짐 (실제 테스트 간헐 실패의 원인) | `AtomicLong` 순번으로 교체 |
| 큐 + 워커 결제 서비스에서 워커들이 각자 "처리했나?"를 확인 | 같은 키 요청에 중복 결제, 200회 중 177회 | `computeIfAbsent`로 확인과 결제를 묶음 |
| 결제 건수만 보고 응답은 확인하지 않음 | 모든 호출자가 같은 결과를 받았는지 알 수 없음 | 모든 응답의 `paymentId`가 같은지 확인 |

### 5단계에서 가설이 틀린 이야기

처음에는 플랫폼 스레드 200개로 처리하면 커넥션 대기 타임아웃이 나지 않을 거라고 예상했습니다. 커넥션을 기다리는 요청은 많아야 190개입니다. 쿼리 하나에 10ms, 커넥션이 10개이니, 먼저 온 순서대로 받는다면 약 0.2초 안에 차례가 옵니다. 그런데 0.5초를 넘겨 실패한 요청이 5번 실행 모두 150건 넘게 나왔습니다(153 ~ 187건).

HikariCP 6.3.3의 `ConcurrentBag.borrow`를 확인해 보니, 기다린 순서대로 커넥션을 주는 구조가 아니었습니다. 커넥션을 빌릴 때 (1) 이 스레드가 전에 쓴 커넥션, (2) 전체 목록에서 비어 있는 커넥션을 먼저 찾고, (3) 없을 때만 대기 줄에 섭니다. 그래서 방금 커넥션을 반납하고 다음 요청을 집어 든 스레드가, 줄에 먼저 서 있던 스레드보다 먼저 커넥션을 가져갈 수 있습니다. 이렇게 순서를 빼앗긴 요청이 0.5초를 넘깁니다. 테스트의 기대값을 이 동작에 맞게 고쳤습니다.

## 5. 실험 방법

### 동시 요청 만들기

스레드를 만드는 대로 바로 실행하면 먼저 시작한 스레드가 일을 끝내 버려서 경쟁이 잘 일어나지 않습니다. 그래서 모든 스레드를 출발선에 세운 뒤 한 번에 출발시킵니다. (`ConcurrencyTestHelper`, `ConcurrentRunner`)

```mermaid
sequenceDiagram
    participant T as 테스트 (메인 스레드)
    participant W as 작업 스레드 N개
    T->>W: 스레드 N개 생성
    W-->>T: readyLatch.countDown() 준비 완료
    T->>T: readyLatch.await() 모두 준비될 때까지 대기
    T->>W: startLatch.countDown() 출발 신호
    W->>W: 동시에 작업 실행
    W-->>T: doneLatch.countDown() 작업 끝 (예외는 기록)
    T->>T: doneLatch.await() 최대 30초
    T->>T: 기록된 예외가 있으면 다시 던지고, 결과 검증
```

### 서버 2대 흉내 내기 (3 · 4단계)

같은 Spring Boot 애플리케이션을 테스트 안에서 2개 띄웁니다. 두 인스턴스는 빈, 락 객체, 메모리 캐시, 커넥션 풀, Redis 클라이언트를 각자 갖고, **MySQL과 Redis만 함께 씁니다.** 실제로 서버를 2대 띄운 것과 같은 조건입니다. MySQL과 Redis는 [Testcontainers](https://testcontainers.com/)가 Docker로 띄웁니다. (`AppInstances`, `InfraContainers`)

```mermaid
flowchart LR
    T["테스트<br/>요청 200건 동시 발사"] -->|짝수 번 요청| A["server-a<br/>Spring 컨텍스트"]
    T -->|홀수 번 요청| B["server-b<br/>Spring 컨텍스트"]
    A --> M[("MySQL 8.0")]
    B --> M
    A --> R[("Redis 7.0")]
    B --> R
```

### 판정 기준

| 시나리오 | 조건 | 정확하다고 보는 기준 |
|---|---|---|
| 재고 (1 · 2단계) | 재고 100개, 요청 150건 | 성공 100건, 남은 재고 0 |
| 재고 (3 · 4단계) | 총재고 100개, 요청 200건, 서버 2대<br/>고경합: 상품 1개(재고 100)<br/>저경합: 상품 100개(각 재고 1), 상품마다 서버 a · b에서 1건씩 | 성공 100건, 남은 재고 0 |
| 결제 멱등성 | 같은 멱등성 키로 요청 100건 | 결제 1건, 완료 응답은 모두 같은 `paymentId`, 끝난 뒤 다시 요청하면 같은 `paymentId` |

결제 실험에서는 외부 결제 대행사(PG) 승인을 지연(1단계 1ms, 3단계 10ms)으로 흉내 냈습니다. 실제 결제처럼 "확인"과 "저장" 사이에 시간이 걸려야 문제가 드러나기 때문입니다.

### 가상 스레드 실험 (5단계)

| 실험 | 조건 | 무엇을 재나 |
|---|---|---|
| 가상 스레드 고정 (`VirtualThreadPinningTest`) | 락을 잡은 채 외부 창고 API(20ms)를 호출하는 예약 요청 20건을 먼저 보내고, 락과 상관없는 요청 100건(1ms I/O)을 바로 뒤에 보낸다. 캐리어 4개 | 상관없는 요청 100건이 끝나기까지 걸린 시간 (0.1초 안이면 "밀리지 않음"), JFR 고정 이벤트 수 |
| 가상 스레드와 커넥션 풀 (`VirtualThreadServerExperimentTest`) | 서버 1대, 10ms 쿼리(`SELECT SLEEP(0.01)`) 요청 1,000건을 한꺼번에 보낸다. 커넥션 10개, 커넥션 대기 시간 0.5초 | 성공 수, 커넥션 대기 타임아웃 수, 1ms마다 기록한 대기 위치별 최대 대기 수 |

- **캐리어 수:** CPU 코어 수와 상관없이 같은 조건에서 재도록 `jdk.virtualThreadScheduler.parallelism=4`로 고정했습니다.
- **고정 이벤트:** JDK에 들어 있는 JFR(Java Flight Recorder)로 `jdk.VirtualThreadPinned` 이벤트를 기록해 셉니다. 처음 쓰는 클래스의 초기화처럼 측정과 상관없는 고정을 빼려고, 워밍업을 먼저 돌리고 10ms 이상 고정된 경우만 셉니다.
- **JDK 25 비교:** 컴파일은 Java 21로 하고, 테스트를 실행하는 JVM만 JDK 25로 바꾼 Gradle 작업(`testOnJdk25`)으로 같은 테스트를 돌립니다.
- **커넥션 대기 시간:** 기본값 30초를 실험 규모에 맞춰 0.5초로 줄였습니다. 요청 1,000건 × 10ms ÷ 커넥션 10개 = 약 1초 동안 줄을 서므로, 차례가 늦은 요청은 0.5초를 넘깁니다.

## 6. 실험 결과

### 6-1. 서버 1대 (1 · 2단계)

Java 20회, Kotlin 15회 반복 실행해 모두 같은 결론이 나왔습니다.

| 시나리오 | 방법 | 결과 |
|---|---|---|
| 재고 (150건 / 재고 100) | 동시성 제어 없음 | ❌ 150건 모두 성공, 재고 -39 ~ -50 (초과 판매) |
| | `synchronized`, `ReentrantLock`, `AtomicInteger` CAS | ✅ 100건 성공, 재고 0 |
| 쿠폰 (150건 / 100장) | `AtomicInteger` CAS | ✅ 100장 발급, 50건 실패 |
| 결제 (같은 키 100건) | 확인 후 저장 (`containsKey` → `put`) | ❌ 결제 100건 |
| | `synchronized`, `ReentrantLock`, `computeIfAbsent`, 큐 + 워커(수정 후) | ✅ 결제 1건, 모두 같은 `paymentId` |
| | Kotlin `getOrPut` | ❌ 응답은 모두 같은 `paymentId`인데 실제 결제는 100건 |
| 코루틴 (Kotlin) | 보호 없음, 스레드 1개 | ❌ 150건 모두 성공, 재고 -50 (스레드가 하나여도 경쟁이 생김) |
| | 임계 구역에 동시에 들어간 최대 코루틴 수 | `ReentrantLock` 10개(상호 배제 실패), `Mutex` 1개 |
| | 상관없는 작업 100개가 끝나기까지 걸린 시간 | `synchronized` 약 400ms, `Mutex` 약 2ms |

### 6-2. 재고 차감, 서버 2대 (3 · 4단계)

요청 200건, 총재고 100개. 시간은 Java 3회 + Kotlin 3회, 총 6회 측정의 중앙값입니다. Java와 Kotlin은 같은 로직이라 정확성 결과가 6회 모두 같았고, 시간 차이는 측정 오차 범위였습니다.

| 전략 | 서버 | 결과 (고경합) | 고경합 시간 | 저경합 시간 | 추가 지표 |
|---|---|---|---|---|---|
| 락 없음 | 1대 | ❌ 200건 성공, 재고 80 남음 | 116ms | - | |
| `synchronized` | 1대 | ✅ 정확 | 226ms | - | |
| `synchronized` | 2대 | ❌ 200건 성공, 재고 0 (100개를 200번 판매) | 201ms | - | |
| `@Transactional` + `synchronized` | 1대 | ❌ 200건 성공, 재고 78 ~ 79 남음 | 98ms | - | |
| 비관적 락 (`SELECT ... FOR UPDATE`) | 2대 | ✅ 정확 | 219ms | 60ms | |
| 낙관적 락 (`@Version` + 재시도) | 2대 | ✅ 정확 | 1,024ms | 84ms | 재시도: 고경합 약 1,840회, 저경합 약 97회 |
| 조건부 UPDATE | 2대 | ✅ 정확 | 206ms | 58ms | |
| MySQL 네임드 락 (`GET_LOCK`) | 2대 | ✅ 정확 | 426ms | 74ms | |
| Redis 스핀 락 (`SET NX` 반복) | 2대 | ✅ 정확 | 1,030ms | 80ms | `SET NX` 요청: 고경합 3,605 ~ 5,443회, 저경합 320 ~ 429회 |
| Redisson 분산 락 | 2대 | ✅ 정확 | 592ms | 96ms | |
| Redis Lua 원자 차감 | 2대 | ✅ 정확 | 4ms | 4ms | 재고를 Redis에만 둠 (DB 미반영) |

읽는 법:

- **서버 1대에서만 맞는 방법은 서버 2대에서 깨집니다.** `synchronized`는 서버 1대에서 정확했지만 2대에서는 100개를 200번 팔았습니다.
- **`@Transactional`과 `synchronized`를 같이 쓰면 서버 1대에서도 깨집니다.** 락은 메서드 안에서 풀리고 커밋은 메서드 밖에서 일어나서, 그 틈에 다음 요청이 커밋 전의 값을 읽습니다.
- **낙관적 락은 충돌이 드물 때만 좋습니다.** 저경합에서는 상품당 재시도 약 1회로 끝났지만, 고경합에서는 재시도가 1,800회를 넘어 가장 느렸습니다.
- **스핀 락은 기다리는 동안 Redis에 요청을 계속 보냅니다.** 요청 200건에 `SET NX`를 수천 번 보냈습니다. Redisson은 락이 풀릴 때 알림을 받아서 이런 반복 요청이 없습니다.
- 시간은 로컬 PC 한 대에서 잰 값이라 절대값보다 **순서와 배수**를 보세요. 실행마다 흔들렸지만(예: 비관적 락 고경합 126 ~ 667ms) 순서는 크게 바뀌지 않았습니다.

### 6-3. 결제 멱등성, 서버 2대 (3 · 4단계)

같은 멱등성 키로 요청 100건. 6회 측정.

| 전략 | 서버 | 실제 결제 | "처리 중" 응답 | 시간 (중앙값) |
|---|---|---|---|---|
| JVM 메모리 캐시 (`computeIfAbsent`) | 1대 | ✅ 1건 | 0건 | 15ms |
| JVM 메모리 캐시 (`computeIfAbsent`) | 2대 | ❌ 2건 (서버마다 1건) | 0건 | 17ms |
| DB 조회 후 저장 | 2대 | ❌ 59 ~ 100건 | 0건 | 48ms |
| DB 유일성 제약 (INSERT 먼저) | 2대 | ✅ 1건 | 84 ~ 99건 | 18ms |
| Redis `SET NX` | 2대 | ✅ 1건 | 99건 | 18ms |

"처리 중" 응답은 먼저 들어온 요청이 결제하는 동안 나머지 요청에 "이미 처리 중"이라고 답한 것입니다. HTTP라면 409를 돌려주고, 클라이언트가 잠시 뒤 같은 키로 다시 요청하면 같은 `paymentId`를 받습니다. 실험에서도 모든 요청이 끝난 뒤 다시 요청해 같은 `paymentId`가 오는 것을 확인했습니다.

### 6-4. 가상 스레드 (5단계)

**락 안에서 I/O를 기다릴 때** (`VirtualThreadPinningTest`, 캐리어 4개, JDK마다 5회 측정의 중앙값)

| JDK | 락 | 상관없는 요청 100건이 끝나기까지 | 고정 이벤트 (10ms 이상) | 예약 20건 전체 |
|---|---|---|---|---|
| 21 | `synchronized` | ❌ 405ms (398 ~ 412) | 20건 | 476ms |
| 21 | `ReentrantLock` | ✅ 3ms | 0건 | 476ms |
| 25 | `synchronized` | ✅ 1ms | 0건 | 481ms |
| 25 | `ReentrantLock` | ✅ 2ms | 0건 | 473ms |

읽는 법:

- **예약 20건은 어느 경우든 한 줄로 처리돼 약 0.47초가 걸렸습니다**(20건 × 20ms). 락이 하는 일(한 번에 하나만)은 같습니다. 차이는 **락과 상관없는 요청**에서 납니다.
- **JDK 21의 `synchronized`는 캐리어 4개를 모두 묶었습니다.** 락을 잡고 I/O를 기다리는 가상 스레드도, 락에 들어가려고 기다리는 가상 스레드도 캐리어를 놓지 못했습니다. 그래서 1ms짜리 요청 100건이 약 0.4초 동안 실행되지 못했습니다. 2단계 코루틴 실험(`synchronized` 약 400ms, `Mutex` 약 2ms)과 같은 현상입니다.
- **JFR 이벤트 수만 보면 고정의 규모를 작게 보게 됩니다.** 이벤트는 락 안에서 기다린 예약 20건에만 남았고, 락에 들어가려고 기다린 경우는 남지 않았습니다. 그래도 그 가상 스레드들이 캐리어를 붙잡았다는 것은 상관없는 요청이 밀린 것으로 알 수 있습니다. 붙잡은 것이 락을 잡은 1개뿐이었다면 남은 캐리어 3개에서 상관없는 요청이 바로 실행됐을 것이기 때문입니다.
- **JDK 24부터는 JEP 491로 `synchronized`도 기다리는 동안 캐리어를 놓아줍니다.** 같은 테스트가 JDK 25에서는 1ms였습니다.
- JDK 25에도 남아 있는 고정이 있습니다. 처음 쓰는 클래스(`AbstractQueuedSynchronizer$ExclusiveNode`)를 다른 스레드가 초기화하는 동안 기다리면서 생긴 0ms 수준의 고정을 실제로 관찰했습니다. 측정에서는 워밍업과 10ms 기준으로 걸렀습니다.

**요청 처리 스레드를 가상 스레드로 바꿀 때** (`VirtualThreadServerExperimentTest`, 5회 측정의 중앙값, 괄호는 범위)

| 요청 처리 방식 | 성공 | 커넥션 대기 타임아웃 | 동시에 처리 중인 요청 (최대) | 기다린 곳 (최대 대기 수) | 소요 시간 | 초당 성공 |
|---|---|---|---|---|---|---|
| 플랫폼 스레드 200개 (Tomcat 기본 최대 스레드 수) | 827건 | ❌ 173건 (153 ~ 187) | 200 | 스레드 풀 큐 800, 커넥션 풀 192 | 1,006ms | 약 820건 |
| 가상 스레드 (요청마다 1개) | 420건 | ❌ 580건 (564 ~ 593) | 1,000 | 커넥션 풀 990 | 525ms | 약 800건 |
| 가상 스레드 + 세마포어(10) | 1,000건 | ✅ 0건 | 1,000 | 세마포어 990, 커넥션 풀 0 | 1,246ms | 약 800건 |

읽는 법:

- **처리량은 셋 다 초당 약 800건으로 같습니다.** 커넥션 10개 × 쿼리 10ms가 상한이기 때문입니다. 가상 스레드가 줄여 주는 것은 스레드 비용이지 DB 처리 시간이 아닙니다.
- **플랫폼 스레드 200개에서도 타임아웃이 났습니다.** HikariCP가 기다린 순서대로 커넥션을 주지 않기 때문입니다([5단계에서 가설이 틀린 이야기](#5단계에서-가설이-틀린-이야기)).
- **가상 스레드는 스레드 풀이 해 주던 동시 실행 제한을 없앱니다.** 1,000건이 한꺼번에 커넥션 풀 앞에 섰고, 58%가 0.5초를 넘겨 실패했습니다. 가상 스레드를 켜면 커넥션 대기 타임아웃이 늘어날 수 있는 이유입니다.
- **세마포어로 커넥션 수만큼만 들여보내면 모두 성공합니다.** 기다리는 곳이 시간 제한이 있는 커넥션 풀에서 시간 제한이 없는 세마포어로 바뀌고, 공정 모드라 먼저 온 순서대로 들어갑니다. 대신 끝없이 기다릴 수 있으므로, 실제 서비스라면 세마포어에도 대기 시간 제한(`tryAcquire(timeout)`)이나 빠른 거절을 정해야 합니다.
- 이 조합(HikariCP 6.3.3, MySQL Connector/J 9.4.0)은 JDK 21에서도 고정 이벤트(1ms 이상)가 세 경우 모두 0건이었습니다. 라이브러리가 안에서 `synchronized`로 I/O를 기다리면 JDK 21에서 고정이 생길 수 있으니, 가상 스레드를 켜기 전에 JFR로 확인하는 것이 좋습니다.

## 7. 요구사항별 선택 가이드

```mermaid
flowchart TD
    Q1{"서버가 1대뿐이고<br/>앞으로도 1대인가?"}
    Q1 -->|예| J["JVM 도구<br/>AtomicInteger, computeIfAbsent,<br/>synchronized, 코루틴이면 Mutex"]
    Q1 -->|아니오| Q2{"무엇을 지키나?"}
    Q2 -->|결제 · 주문 중복| I["DB 유일성 제약 INSERT 먼저<br/>트래픽이 크면 앞단에 Redis SET NX"]
    Q2 -->|DB 밖 작업까지 한 번에 하나만| D["Redisson 분산 락<br/>Redis가 없으면 MySQL 네임드 락"]
    Q2 -->|재고 · 쿠폰 같은 숫자| Q3{"한 상품에 순간적으로<br/>요청이 몰리는 선착순인가?"}
    Q3 -->|예, DB가 버티기 어려움| L["Redis Lua 원자 차감<br/>DB 반영은 따로 설계"]
    Q3 -->|아니오| Q4{"차감을 SQL 한 문장으로<br/>표현할 수 있나?"}
    Q4 -->|예| U["조건부 UPDATE"]
    Q4 -->|아니오, 읽고 판단할 것이 많음| Q5{"충돌이 잦은가?"}
    Q5 -->|잦음| P["비관적 락"]
    Q5 -->|드묾| O["낙관적 락 + 재시도"]
```

| 요구사항 | 추천 | 실험 근거 | 주의할 점 |
|---|---|---|---|
| 서버 1대, 메모리 안의 값 | `AtomicInteger`, `ConcurrentHashMap.computeIfAbsent`, 코루틴이면 `Mutex` | 1 · 2단계 모두 정확 | 서버를 늘리는 순간 깨진다. Kotlin `getOrPut`은 쓰지 않는다 |
| 서버 여러 대, 숫자 하나를 조건부로 차감 (재고, 쿠폰 수량) | 조건부 UPDATE | 정확, 고경합 206ms로 비관적 락과 비슷하게 빠름, 코드 한 줄 | 차감 조건을 SQL 한 문장으로 표현할 수 있을 때만 |
| 읽은 값을 보고 여러 판단을 하거나 여러 행을 고침 | 비관적 락 | 고경합에서도 재시도 없이 정확 | 기다리는 동안 커넥션을 붙잡는다. 여러 행을 잠그는 순서가 엇갈리면 교착 상태 |
| 충돌이 드문 수정 (회원 정보, 게시글 수정 등) | 낙관적 락 + 재시도 | 저경합 재시도 상품당 약 1회 | 고경합이면 재시도가 폭증해 가장 느리다. 선착순에는 맞지 않다 |
| 선착순처럼 한 곳에 순간적으로 몰리는 트래픽 | Redis Lua 원자 차감 | 200건 약 4ms, 정확 | Redis가 재고의 기준이 된다. DB 반영, Redis 장애 시 복구를 따로 설계해야 한다 |
| DB 밖 작업까지 한 번에 하나만 (외부 API 호출, 여러 저장소) | Redisson 분산 락 | 정확, 락이 풀리면 알림을 받아 반복 요청이 없음 | 락은 반드시 트랜잭션 커밋 뒤에 푼다. 락 만료 시간과 작업 시간을 함께 설계 |
| Redis 없이 분산 락이 필요 | MySQL 네임드 락 | 정확 | 락이 커넥션에 붙으므로 락 전용 커넥션 풀이 필요하다. DB 부하가 늘어난다 |
| 결제 · 주문 중복 방지 | DB 유일성 제약 INSERT 먼저 (+ 앞단 Redis `SET NX`) | 서버 2대, 100건 → 결제 1건 | "처리 중" 응답 정책을 정하고, 결제 실패 시 기록을 지워 재시도를 허용한다 |

**쓰지 말아야 할 방법** (실험에서 모두 실패)

- `@Transactional` 메서드에 `synchronized`: 서버 1대에서도 갱신 손실
- 조회한 뒤 없으면 저장: 서버 2대에서 결제 59 ~ 100건
- 서버 여러 대에서 JVM 락 · 메모리 캐시: 서버 수만큼 중복
- 직접 만든 스핀 락: 정확하긴 하지만 Redis에 요청이 몰린다. Redisson을 쓴다
- Kotlin `ConcurrentMap.getOrPut`에 부수 효과(결제 등)가 있는 람다: 값은 한 번만 들어가도 람다는 여러 번 실행된다

**가상 스레드를 도입한다면** (5단계 실험 근거)

| 확인할 것 | 실험에서 본 것 | 대응 |
|---|---|---|
| JDK 버전 | JDK 21에서 `synchronized` 안의 I/O가 캐리어를 고정해 상관없는 요청이 405ms 밀림 (JDK 25는 1ms) | JDK 24 이상을 쓴다. JDK 21에 머문다면 락 안에서 I/O를 하는 곳은 `ReentrantLock`으로 바꾸고, 쓰는 라이브러리도 JFR `jdk.VirtualThreadPinned`로 확인한다 |
| DB처럼 한정된 자원 앞의 동시 실행 수 | 스레드 풀의 제한이 사라져 요청 1,000건이 커넥션 풀로 몰리고 580건이 타임아웃 | 세마포어로 커넥션 수만큼만 들여보낸다 (타임아웃 0건). 세마포어에도 대기 시간 제한을 둔다 |
| 기대 효과 | 병목이 DB면 처리량은 그대로 (세 방식 모두 초당 약 800건) | 가상 스레드는 스레드 비용을 줄이는 도구다. DB가 병목이면 DB 쪽(쿼리, 커넥션 수)을 먼저 본다 |

## 8. 테스트별 시퀀스 다이어그램

각 항목을 누르면 다이어그램이 펼쳐집니다. 1 · 2단계 테스트와 3 · 4단계 테스트는 Java와 Kotlin이 같은 흐름이므로 다이어그램을 함께 씁니다. 8-7과 8-8은 5단계(가상 스레드) 실험입니다.

### 8-1. 재고 차감, 서버 1대 (`StockTest`)

<details>
<summary><b>동시성 제어 없음</b>: 재고보다 많이 팔린다</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant P as Product (재고 1)
    A->>P: stock >= 1 ? → 재고 1, 통과
    B->>P: stock >= 1 ? → 아직 1, 통과
    A->>P: stock -= 1 → 재고 0
    B->>P: stock -= 1 → 재고 -1
    Note over A,P: 둘 다 성공해서 초과 판매<br/>stock -= 1은 읽기 · 계산 · 쓰기 3단계라 서로 덮어쓰는 갱신 손실도 생긴다
    Note over A,P: 결과 (150건 / 재고 100): 150건 성공, 재고 -39 ~ -50
```

</details>

<details>
<summary><b>synchronized</b>: 한 번에 한 스레드만 들어간다</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant P as SynchronizedProduct
    A->>P: decreaseStock(1) 모니터 획득
    B->>P: decreaseStock(1)
    Note over B,P: 모니터를 얻을 때까지 BLOCKED
    P-->>A: 검사 + 차감 후 true, 모니터 해제
    P-->>B: 모니터 획득, 검사 + 차감
    Note over A,P: 결과: 100건 성공, 50건 재고 부족, 재고 0
```

</details>

<details>
<summary><b>ReentrantLock</b>: 공정 모드 + 2초 대기 제한</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant L as ReentrantLock (공정 모드)
    participant P as LockProduct
    A->>L: tryLock(2초)
    L-->>A: 획득
    B->>L: tryLock(2초)
    Note over B,L: 먼저 온 순서대로 대기
    A->>P: 검사 + 차감
    A->>L: unlock() (finally에서 반드시)
    L-->>B: 획득
    B->>P: 검사 + 차감
    B->>L: unlock()
    Note over A,P: 2초 안에 못 얻으면 TimeoutException, 헬퍼가 테스트 실패로 처리
```

</details>

<details>
<summary><b>AtomicInteger CAS</b>: 락 없이 "읽은 값 그대로일 때만 바꾸기"를 반복</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant S as AtomicInteger (재고 5)
    A->>S: get() → 5
    B->>S: get() → 5
    A->>S: compareAndSet(5, 4)
    S-->>A: 성공, 재고 4
    B->>S: compareAndSet(5, 4)
    S-->>B: 실패, 현재 값이 5가 아님
    B->>S: 다시 get() → 4
    B->>S: compareAndSet(4, 3)
    S-->>B: 성공, 재고 3
    Note over A,S: 결과: 100건 성공, 재고 0
```

</details>

### 8-2. 선착순 쿠폰, 서버 1대 (`CouponTest`)

<details>
<summary><b>쿠폰 선착순 발급</b>: 수량보다 많이 요청해도 수량만큼만 발급</summary>

```mermaid
sequenceDiagram
    participant U as 사용자 150명 (스레드)
    participant M as CouponManager (ConcurrentHashMap, 읽기만)
    participant C as 쿠폰 신규가입_10% (AtomicInteger 100)
    U->>M: issueCoupon(신규가입_10%)
    M->>C: issue()
    loop 발급 성공 또는 소진까지
        C->>C: current = get()
        alt current <= 0
            C-->>U: false (소진)
        else compareAndSet(current, current - 1) 성공
            C-->>U: true (발급)
        end
    end
    Note over U,C: 결과: 100명 발급, 50명 실패, 다른 쿠폰 수량은 그대로<br/>실제로 검증되는 것은 맵이 아니라 쿠폰의 CAS
```

</details>

### 8-3. 결제 멱등성, 서버 1대 (`PaymentIdempotencyTest`)

<details>
<summary><b>순차 요청 2번</b>: 순서대로 오면 문제없다</summary>

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant S as PaymentService
    participant M as 처리 결과 캐시
    participant R as 저장소
    C->>S: pay(요청, payment_001)
    S->>M: containsKey → 없음
    S->>R: PG 승인 후 save(결제)
    S->>M: put(키, 응답)
    S-->>C: paymentId 1
    C->>S: pay(요청, payment_001) 한 번 더
    S->>M: containsKey → 있음
    S-->>C: 저장된 응답, paymentId 1
    Note over C,R: 결과: 결제 1건
```

</details>

<details>
<summary><b>보호 장치 없음, 동시 요청</b>: 같은 키로 결제가 여러 번 일어난다</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant M as 처리 결과 캐시 (ConcurrentHashMap)
    participant R as 저장소
    A->>M: containsKey → 없음
    B->>M: containsKey → 없음
    A->>R: PG 승인 1ms, save(결제 1)
    B->>R: PG 승인 1ms, save(결제 2)
    A->>M: put(키, 응답 1)
    B->>M: put(키, 응답 2) 덮어씀
    Note over A,R: ConcurrentHashMap도 확인과 저장을 나눠 부르면 원자적이지 않다<br/>결과: 같은 키 100건 → 결제 100건
```

</details>

<details>
<summary><b>synchronized</b>: 결제 1건, 모두 같은 응답</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant S as SynchronizedPaymentService
    A->>S: pay(키) 모니터 획득
    B->>S: pay(키)
    Note over B,S: BLOCKED (키가 달라도 기다린다)
    S->>S: 캐시 확인 → 없음 → PG 승인 → 저장 → 캐시에 기록
    S-->>A: paymentId 1, 모니터 해제
    S->>S: B 차례: 캐시 확인 → 있음
    S-->>B: paymentId 1
    Note over A,S: 결과: 결제 1건, 100명 모두 같은 paymentId
```

</details>

<details>
<summary><b>ReentrantLock</b>: 결제 1건, 모두 같은 응답</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant L as ReentrantLock
    participant S as LockPaymentService
    A->>L: tryLock(2초) → 획득
    B->>L: tryLock(2초) → 대기
    A->>S: 캐시 확인 → 없음 → PG 승인 → 저장 → 캐시에 기록
    A->>L: unlock()
    L-->>B: 획득
    B->>S: 캐시 확인 → 있음, paymentId 1
    B->>L: unlock()
    Note over A,S: 결과: 결제 1건, 모두 같은 paymentId
```

</details>

<details>
<summary><b>BlockingQueue + 워커 5개</b>: 워커끼리 경쟁해도 결제 1건 (수정 후)</summary>

```mermaid
sequenceDiagram
    participant C as 요청 스레드 100개
    participant Q as BlockingQueue
    participant W1 as 워커 1
    participant W2 as 워커 2
    participant M as 처리 결과 캐시
    C->>Q: put(작업), Future를 바로 받음
    par 워커들이 동시에 꺼냄
        W1->>Q: take() → 작업 1
        W1->>M: computeIfAbsent(키) → 결제 생성
    and
        W2->>Q: take() → 작업 2
        W2->>M: computeIfAbsent(키) → W1이 끝날 때까지 대기, 기존 응답
    end
    W1-->>C: future 완료, paymentId 1
    W2-->>C: future 완료, paymentId 1
    Note over C,M: 수정 전에는 워커마다 containsKey로 확인해 200회 중 177회 중복 결제<br/>결과: 결제 1건, 모두 같은 paymentId
```

</details>

<details>
<summary><b>computeIfAbsent</b>: 키 단위로 확인 + 생성 + 저장을 한 번에</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant M as ConcurrentHashMap
    participant R as 저장소
    A->>M: computeIfAbsent(키, 결제 함수)
    Note over M: 키가 속한 칸(bin)을 잠그고 함수 실행
    B->>M: computeIfAbsent(키, 결제 함수)
    Note over B,M: 같은 칸이 잠겨 있어 대기
    M->>R: PG 승인 → save(결제 1)
    M-->>A: 응답 1, 칸 잠금 해제
    M-->>B: 이미 있는 응답 1 (함수는 실행하지 않음)
    Note over A,R: 결과: 결제 1건<br/>함수 안에서 오래 걸리는 일을 하면 같은 칸의 다른 키도 기다린다
```

</details>

<details>
<summary><b>compute, 키 3개</b>: 키가 다르면 병렬로 처리</summary>

```mermaid
sequenceDiagram
    participant T as 스레드 90개 (번호 % 3으로 키 배정)
    participant M as ConcurrentHashMap
    participant R as 저장소
    par 키가 다르면 서로 기다리지 않음
        T->>M: compute(pay_1) → 처음이면 결제
    and
        T->>M: compute(pay_2) → 처음이면 결제
    and
        T->>M: compute(pay_3) → 처음이면 결제
    end
    M->>R: 키마다 save 1번
    Note over T,R: 결과: 키마다 결제 1건, 총 3건
```

</details>

### 8-4. Kotlin 전용 실험 (`inmemory-kotlin`)

<details>
<summary><b>getOrPut</b>: 응답은 하나로 모여도 결제는 여러 번 일어난다</summary>

```mermaid
sequenceDiagram
    participant A as 스레드 A
    participant B as 스레드 B
    participant M as ConcurrentHashMap
    participant R as 저장소
    A->>M: get(키) → 없음
    B->>M: get(키) → 없음
    A->>R: 람다 실행: PG 승인 → save(결제 1)
    B->>R: 람다 실행: PG 승인 → save(결제 2)
    A->>M: putIfAbsent(키, 응답 1) → 들어감
    B->>M: putIfAbsent(키, 응답 2) → 이미 있음
    M-->>B: 응답 1을 돌려줌
    Note over A,R: 호출자는 모두 paymentId 1을 받아 멀쩡해 보이지만 결제는 2건<br/>결과: 같은 키 100건 → 응답 1종류, 실제 결제 100건
```

</details>

<details>
<summary><b>코루틴, 스레드 1개</b>: suspend 지점에서 다른 코루틴이 끼어든다</summary>

```mermaid
sequenceDiagram
    participant T as 스레드 1개
    participant C1 as 코루틴 1
    participant C2 as 코루틴 2
    participant S as stock (100)
    T->>C1: 실행
    C1->>S: stock >= 1 ? → 통과
    C1->>C1: delay(1) 멈추고 스레드를 내놓음
    T->>C2: 실행
    C2->>S: stock >= 1 ? → 통과
    C2->>C2: delay(1)
    T->>C1: 재개 → stock -= 1
    T->>C2: 재개 → stock -= 1
    Note over T,S: 스레드가 하나여도 멈춘 사이에 다른 코루틴이 같은 값을 읽는다<br/>결과: 150개 모두 성공, 재고 -50 (매번 같은 결과)
```

</details>

<details>
<summary><b>Mutex</b>: 여러 스레드의 코루틴 150개가 재고 100개를 정확히 차감</summary>

```mermaid
sequenceDiagram
    participant C1 as 코루틴 1
    participant C2 as 코루틴 2
    participant X as Mutex
    C1->>X: withLock 진입
    C2->>X: withLock 시도
    Note over C2,X: 코루틴만 멈춤(suspend), 스레드는 다른 코루틴을 실행
    C1->>C1: 검사 → delay(1) → 차감
    C1->>X: 해제
    X-->>C2: 재개 (다른 스레드에서 재개될 수 있음)
    C2->>C2: 검사 → delay(1) → 차감
    Note over C1,X: 결과: 150개 중 100개 성공, 재고 0
```

</details>

<details>
<summary><b>ReentrantLock과 코루틴</b>: 같은 스레드의 코루틴들을 서로 막지 못한다</summary>

```mermaid
sequenceDiagram
    participant T as 스레드 1개
    participant C1 as 코루틴 1
    participant C2 as 코루틴 2
    participant L as ReentrantLock
    C1->>L: lock() → 주인: 스레드 T
    C1->>C1: delay(10) 스레드 T를 내놓음
    T->>C2: 실행
    C2->>L: lock() → 주인이 이미 스레드 T, 재진입 허용
    Note over C1,L: 두 코루틴이 동시에 임계 구역 안에 있다
    Note over T,L: 결과: 동시에 들어간 최대 수 ReentrantLock 10개, Mutex 1개<br/>synchronized 블록 안에서 delay를 부르는 코드는 아예 컴파일되지 않는다
```

</details>

<details>
<summary><b>synchronized와 Mutex의 스레드 점유</b>: 기다리는 동안 스레드를 붙잡는가</summary>

```mermaid
sequenceDiagram
    participant P as 스레드 4개
    participant L as 락 경쟁 작업 20개 (각 20ms)
    participant O as 상관없는 작업 100개 (각 1ms)
    Note over P,O: synchronized + Thread.sleep
    L->>P: 1개는 락을 잡고 sleep, 3개는 모니터 대기로 스레드를 붙잡음
    O->>P: 실행할 스레드가 없어 대기
    Note over P,O: 락 작업 20개가 다 끝나야 실행 → 약 400ms
    Note over P,O: Mutex + delay
    L->>P: 기다리는 코루틴은 suspend, 스레드 반납
    O->>P: 남는 스레드에서 바로 실행 → 약 2ms
```

</details>

### 8-5. 재고 차감, 서버 2대 + MySQL · Redis (`StockLockExperimentTest`)

<details>
<summary><b>락 없음</b>: 서버 1대에서도 갱신 손실</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A
    participant B as 요청 B
    participant DB as MySQL (재고 100)
    A->>DB: BEGIN, SELECT quantity → 100
    B->>DB: BEGIN, SELECT quantity → 100
    A->>A: 100 - 1 = 99
    B->>B: 100 - 1 = 99
    A->>DB: UPDATE quantity = 99, COMMIT
    B->>DB: UPDATE quantity = 99, COMMIT
    Note over A,DB: 두 건 팔렸는데 재고는 1만 줄었다 (갱신 손실)<br/>결과: 200건 모두 성공, 재고 80 남음
```

</details>

<details>
<summary><b>synchronized, 서버 1대</b>: 커밋까지 끝내고 락을 풀어서 정확</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A
    participant B as 요청 B
    participant F as server-a SynchronizedStockFacade
    participant DB as MySQL
    A->>F: decrease() 모니터 획득
    B->>F: decrease()
    Note over B,F: BLOCKED
    F->>DB: A: BEGIN, SELECT, UPDATE, COMMIT
    F-->>A: true, 모니터 해제
    F->>DB: B: BEGIN, SELECT (커밋된 값), UPDATE, COMMIT
    Note over A,DB: 결과: 100건 성공, 재고 0
```

</details>

<details>
<summary><b>synchronized, 서버 2대</b>: 서버마다 락이 따로 있어 서로를 막지 못한다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A
    participant MA as server-a 모니터
    participant B as 요청 B
    participant MB as server-b 모니터
    participant DB as MySQL (재고 100)
    A->>MA: 모니터 획득
    B->>MB: 모니터 획득 (다른 서버의 다른 객체라 막히지 않음)
    MA->>DB: SELECT → 100
    MB->>DB: SELECT → 100
    MA->>DB: UPDATE 99, COMMIT
    MB->>DB: UPDATE 99, COMMIT
    Note over A,DB: 결과: 200건 모두 성공, 재고 0 (100개를 200번 판매)
```

</details>

<details>
<summary><b>@Transactional + synchronized</b>: 락은 메서드 안, 커밋은 메서드 밖</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A
    participant B as 요청 B
    participant P as Spring 프록시 (@Transactional)
    participant S as synchronized 메서드
    participant DB as MySQL
    A->>P: decrease()
    P->>DB: A 트랜잭션 시작
    P->>S: A 진입, 모니터 획득
    B->>P: decrease()
    P->>DB: B 트랜잭션 시작
    Note over B,S: B는 모니터 대기
    S->>DB: A: SELECT 100, 메모리에서 99로 변경
    S-->>P: A 메서드 끝, 모니터 해제
    P->>S: B 진입
    S->>DB: B: SELECT → 아직 100 (A가 커밋 전)
    P->>DB: A: UPDATE 99, COMMIT
    S-->>P: B 메서드 끝
    P->>DB: B: UPDATE 99, COMMIT
    Note over A,DB: 결과: 서버 1대인데도 200건 성공, 재고 78 ~ 79 남음
```

</details>

<details>
<summary><b>비관적 락</b>: DB가 행을 잠가 줄을 세운다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant DB as MySQL
    A->>DB: BEGIN, SELECT ... FOR UPDATE (행 잠금)
    B->>DB: BEGIN, SELECT ... FOR UPDATE
    Note over B,DB: A가 끝날 때까지 DB에서 대기 (커넥션을 붙잡은 채)
    A->>DB: UPDATE 99, COMMIT (잠금 해제)
    DB-->>B: 최신 값 99를 읽음
    B->>DB: UPDATE 98, COMMIT
    Note over A,DB: 서버가 몇 대든 DB가 줄을 세운다. 결과: 정확, 고경합 219ms
```

</details>

<details>
<summary><b>낙관적 락</b>: 잠그지 않고, 충돌하면 다시</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant DB as MySQL
    A->>DB: SELECT quantity 100, version 7
    B->>DB: SELECT quantity 100, version 7
    A->>DB: UPDATE quantity 99, version 8 WHERE version = 7 → 1행
    A->>DB: COMMIT
    B->>DB: UPDATE quantity 99, version 8 WHERE version = 7 → 0행
    DB-->>B: OptimisticLockingFailureException
    B->>B: 1 ~ 10ms 쉬고 처음부터 다시
    B->>DB: SELECT quantity 99, version 8 → UPDATE ... WHERE version = 8 → 1행
    Note over A,DB: 결과: 정확. 재시도 고경합 약 1,840회 (1,024ms), 저경합 약 97회 (84ms)
```

</details>

<details>
<summary><b>조건부 UPDATE</b>: 확인과 차감을 SQL 한 문장으로</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant DB as MySQL
    A->>DB: UPDATE stock SET quantity = quantity - 1 WHERE product_id = 1 AND quantity >= 1
    B->>DB: 같은 UPDATE
    Note over B,DB: 같은 행이면 A가 커밋할 때까지 대기
    DB-->>A: 1행 변경 → 성공
    DB-->>B: 최신 값으로 조건을 다시 확인 → 1행이면 성공, 0행이면 재고 부족
    Note over A,DB: 애플리케이션이 값을 읽지 않아 갱신 손실이 없다. 결과: 정확, 고경합 206ms
```

</details>

<details>
<summary><b>MySQL 네임드 락</b>: GET_LOCK으로 이름에 락을 건다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant DB as MySQL
    A->>DB: 락 전용 커넥션: SELECT GET_LOCK(stock:1, 30) → 1
    B->>DB: 락 전용 커넥션: SELECT GET_LOCK(stock:1, 30)
    Note over B,DB: 최대 30초 대기
    A->>DB: 업무 커넥션: BEGIN, SELECT, UPDATE, COMMIT
    A->>DB: 락 전용 커넥션: SELECT RELEASE_LOCK(stock:1)
    DB-->>B: 1 (획득)
    B->>DB: 업무 커넥션: BEGIN, SELECT, UPDATE, COMMIT
    B->>DB: RELEASE_LOCK
    Note over A,DB: 락은 커넥션에 붙어서 업무용과 다른 커넥션 풀을 쓴다 (같은 풀이면 교착 위험)
```

</details>

<details>
<summary><b>Redis 스핀 락</b>: 락이 풀렸는지 계속 묻는다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant R as Redis
    participant DB as MySQL
    A->>R: SET lock:stock:1 토큰A NX (만료 3초) → OK
    B->>R: SET lock:stock:1 토큰B NX → 실패
    loop 20ms마다 다시 시도
        B->>R: SET NX → 실패
    end
    A->>DB: BEGIN, SELECT, UPDATE, COMMIT
    A->>R: Lua: 값이 토큰A일 때만 DEL
    B->>R: SET NX → OK
    B->>DB: BEGIN, SELECT, UPDATE, COMMIT
    B->>R: Lua: 값이 토큰B일 때만 DEL
    Note over A,DB: 결과: 정확. 고경합에서 요청 200건에 SET NX 3,605 ~ 5,443회
```

</details>

<details>
<summary><b>Redisson 분산 락</b>: 락이 풀리면 알림을 받는다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant R as Redis
    participant DB as MySQL
    A->>R: tryLock → 성공
    Note over A,R: watchdog이 락을 잡은 동안 만료 시간을 자동으로 늘려 줌
    B->>R: tryLock → 실패, 해제 알림 채널 구독
    Note over B,R: 묻지 않고 알림을 기다린다 (최대 30초)
    A->>DB: BEGIN, SELECT, UPDATE, COMMIT
    A->>R: unlock, 해제 메시지 발행
    R-->>B: 해제 알림
    B->>R: tryLock → 성공
    B->>DB: BEGIN, SELECT, UPDATE, COMMIT
    B->>R: unlock
    Note over A,DB: 결과: 정확, 고경합 592ms
```

</details>

<details>
<summary><b>Redis Lua 원자 차감</b>: 재고를 Redis에 두고 스크립트로 한 번에</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant R as Redis (stock:1 = 100)
    A->>R: EVAL 차감 스크립트 (GET, 부족하면 -1, 아니면 DECRBY)
    B->>R: EVAL 같은 스크립트
    Note over R: Redis는 명령을 하나씩 실행해서 스크립트 전체가 원자적
    R-->>A: 99
    R-->>B: 98
    Note over A,R: 결과: 정확, 200건 약 4ms<br/>DB에는 반영되지 않아 동기화를 따로 설계해야 한다
```

</details>

### 8-6. 결제 멱등성, 서버 2대 + MySQL · Redis (`PaymentIdempotencyExperimentTest`)

<details>
<summary><b>JVM 메모리 캐시, 서버 1대</b>: 결제 1건</summary>

```mermaid
sequenceDiagram
    participant C as 요청 100건
    participant S as server-a 메모리 캐시 (computeIfAbsent)
    participant DB as MySQL payment
    C->>S: pay(키) 100번
    S->>DB: 첫 요청만: PG 승인 → INSERT payment
    S-->>C: 모두 같은 paymentId
    Note over C,DB: 결과: 결제 1건
```

</details>

<details>
<summary><b>JVM 메모리 캐시, 서버 2대</b>: 서버마다 1건씩 결제</summary>

```mermaid
sequenceDiagram
    participant A as 짝수 번 요청
    participant SA as server-a 캐시
    participant B as 홀수 번 요청
    participant SB as server-b 캐시
    participant DB as MySQL payment
    A->>SA: pay(키)
    B->>SB: pay(키)
    SA->>DB: 캐시에 없음 → INSERT 결제 1
    SB->>DB: 캐시에 없음 → INSERT 결제 2
    Note over A,DB: 캐시가 서버마다 따로 있다. 결과: 결제 2건 (서버 수만큼)
```

</details>

<details>
<summary><b>DB 조회 후 저장</b>: 조회와 저장 사이가 비어 있다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant DB as MySQL payment
    A->>DB: SELECT ... WHERE idempotency_key = 키 → 없음
    B->>DB: SELECT ... WHERE idempotency_key = 키 → 없음
    A->>A: PG 승인 10ms
    B->>B: PG 승인 10ms
    A->>DB: INSERT 결제 1
    B->>DB: INSERT 결제 2
    Note over A,DB: 결과: 요청 100건 → 결제 59 ~ 100건
```

</details>

<details>
<summary><b>DB 유일성 제약</b>: INSERT로 먼저 자리를 잡는다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant DB as MySQL
    A->>DB: INSERT idempotency_record (키, IN_PROGRESS) → 성공
    B->>DB: INSERT idempotency_record (키, IN_PROGRESS)
    DB-->>B: DuplicateKeyException (PRIMARY KEY 중복)
    B->>DB: SELECT status → IN_PROGRESS
    B-->>B: 처리 중 응답 (HTTP라면 409, 잠시 뒤 재요청)
    A->>A: PG 승인
    A->>DB: BEGIN, INSERT payment, UPDATE record → COMPLETED, COMMIT
    Note over A,DB: 나중에 같은 키로 다시 요청하면 COMPLETED와 paymentId를 돌려준다<br/>결제가 실패하면 IN_PROGRESS 기록을 지워 다시 시도할 수 있게 한다
```

</details>

<details>
<summary><b>Redis SET NX</b>: DB까지 가지 않고 자리를 잡는다</summary>

```mermaid
sequenceDiagram
    participant A as 요청 A (server-a)
    participant B as 요청 B (server-b)
    participant R as Redis
    participant DB as MySQL
    A->>R: SET idempotency:키 IN_PROGRESS NX (만료 30초) → OK
    B->>R: SET idempotency:키 IN_PROGRESS NX → 실패
    B->>R: GET → IN_PROGRESS
    B-->>B: 처리 중 응답
    A->>A: PG 승인
    A->>DB: INSERT payment
    A->>R: SET idempotency:키 paymentId (만료 24시간)
    Note over A,DB: 결과: 결제 1건<br/>Redis와 DB는 한 트랜잭션이 아니므로, 실무에서는 DB 유일성 제약을 최종 안전장치로 함께 두는 것이 좋다
```

</details>

### 8-7. 가상 스레드 고정 (`VirtualThreadPinningTest`)

<details>
<summary><b>JDK 21, synchronized</b>: 캐리어 4개가 모두 묶여 상관없는 요청이 밀린다</summary>

```mermaid
sequenceDiagram
    participant C as 캐리어 4개 (OS 스레드)
    participant R1 as 예약 1 (가상 스레드)
    participant R2 as 예약 2 ~ 4
    participant Q as 대기열: 예약 5 ~ 20, 상관없는 요청 100개
    participant W as 창고 API
    C->>R1: 캐리어 1에서 실행
    R1->>R1: synchronized 진입
    R1->>W: 실재고 확인 (20ms)
    Note over C,R1: 응답을 기다리는 동안 캐리어 1을 놓지 못함 (고정, JFR 이벤트 기록)
    C->>R2: 캐리어 2 ~ 4에서 실행
    R2->>R2: synchronized 진입 시도 → 대기
    Note over C,R2: 락을 기다리는 동안에도 캐리어를 붙잡음 (JFR 이벤트는 남지 않음)
    Note over C,Q: 빈 캐리어가 없어 대기열의 작업이 실행되지 못함
    W-->>R1: 응답
    R1->>R1: 예약 수 +1, synchronized 해제, 캐리어 1 반납
    C->>Q: 캐리어 1에서 대기열 앞쪽의 예약 요청 실행 → 다시 고정
    Note over C,Q: 남은 예약이 캐리어 수보다 적어져야 상관없는 요청이 실행된다<br/>결과: 상관없는 요청 100건 405ms, 고정 이벤트 20건
```

</details>

<details>
<summary><b>ReentrantLock (JDK 21 · 25), JDK 25의 synchronized</b>: 기다리는 동안 캐리어를 놓아준다</summary>

```mermaid
sequenceDiagram
    participant C as 캐리어 4개 (OS 스레드)
    participant R1 as 예약 1 (가상 스레드)
    participant R2 as 예약 2 ~ 20
    participant O as 상관없는 요청 100개
    participant W as 창고 API
    C->>R1: 실행
    R1->>R1: 락 획득
    R1->>W: 실재고 확인 (20ms)
    Note over C,R1: 가상 스레드가 캐리어에서 내려옴 (unmount)
    C->>R2: 실행
    R2->>R2: 락 시도 → park, 캐리어에서 내려옴
    C->>O: 비어 있는 캐리어에서 바로 실행
    O-->>C: 1ms 뒤 모두 끝남
    W-->>R1: 응답 → 비어 있는 아무 캐리어에서 이어서 실행
    R1->>R1: 예약 수 +1, 락 해제 → 다음 대기자를 깨움
    Note over C,W: 예약 20건은 여전히 한 줄로 처리 (약 0.47초)<br/>결과: 상관없는 요청 100건 1 ~ 3ms, 고정 이벤트 0건
```

</details>

### 8-8. 가상 스레드와 커넥션 풀 (`VirtualThreadServerExperimentTest`)

<details>
<summary><b>플랫폼 스레드 200개</b>: 동시 실행은 200개로 묶이지만 커넥션 순서를 빼앗긴 요청이 실패한다</summary>

```mermaid
sequenceDiagram
    participant Q as 스레드 풀 큐
    participant T as 플랫폼 스레드 200개
    participant P as 커넥션 풀 (10개, 대기 0.5초)
    participant DB as MySQL
    Note over Q,T: 요청 1,000건 중 200건은 스레드가 잡고, 800건은 큐에서 대기 (시간 제한 없음)
    T->>P: 200건이 커넥션 요청
    P-->>T: 10건은 바로 받음
    Note over T,P: 약 190건은 커넥션 대기 줄에 섬
    T->>DB: SELECT SLEEP(0.01)
    DB-->>T: 10ms 뒤 응답
    T->>P: 커넥션 반납
    T->>Q: 다음 요청을 꺼냄
    T->>P: 바로 다시 커넥션 요청
    Note over T,P: HikariCP는 빈 커넥션을 먼저 찾고, 없을 때만 줄에 세운다<br/>방금 반납한 스레드가 줄에 서 있던 스레드보다 먼저 가져갈 수 있다
    P-->>T: 순서를 빼앗겨 0.5초를 넘긴 요청은 실패
    Note over Q,DB: 결과: 성공 827건, 타임아웃 173건, 1,006ms
```

</details>

<details>
<summary><b>가상 스레드</b>: 1,000건이 한꺼번에 커넥션 풀 앞에 선다</summary>

```mermaid
sequenceDiagram
    participant V as 가상 스레드 1,000개
    participant P as 커넥션 풀 (10개, 대기 0.5초)
    participant DB as MySQL
    V->>P: 1,000건이 한꺼번에 커넥션 요청
    P-->>V: 10건만 받음
    Note over V,P: 990건이 커넥션 대기 줄에 섬 (기다리는 가상 스레드는 캐리어를 놓아줌)
    loop 10ms마다 약 10건씩
        V->>DB: SELECT SLEEP(0.01)
        DB-->>V: 응답, 커넥션 반납
    end
    P-->>V: 0.5초 안에 차례가 오지 않은 요청은 실패
    Note over V,DB: 0.5초 동안 처리할 수 있는 양은 약 500건<br/>결과: 성공 420건, 타임아웃 580건, 525ms
```

</details>

<details>
<summary><b>가상 스레드 + 세마포어</b>: 커넥션 수만큼만 들여보내 모두 성공한다</summary>

```mermaid
sequenceDiagram
    participant V as 가상 스레드 1,000개
    participant S as 세마포어 (허가 10개, 공정 모드)
    participant P as 커넥션 풀 (10개)
    participant DB as MySQL
    V->>S: acquire()
    S-->>V: 10건만 통과
    Note over V,S: 990건은 세마포어 앞에서 대기 (시간 제한 없음, 먼저 온 순서대로)
    V->>P: 통과한 10건만 커넥션 요청 → 바로 받음
    V->>DB: SELECT SLEEP(0.01)
    DB-->>V: 응답
    V->>P: 커넥션 반납
    V->>S: release() → 다음 요청 통과
    Note over V,DB: 커넥션 풀 앞 대기 0<br/>결과: 1,000건 모두 성공, 1,246ms
```

</details>

## 9. 실행 방법

**필요한 것**

- JDK 21. 5단계 비교 실험은 JDK 25도 씁니다. 설치되어 있지 않으면 Gradle이 자동으로 내려받습니다(foojay toolchain resolver)
- Docker (3 · 4 · 5단계에서 MySQL 8.0, Redis 7.0 컨테이너를 띄웁니다. 이미지가 없으면 처음 실행할 때 받습니다)

```bash
# 전체 실험 (약 1분)
./gradlew test

# 단계별
./gradlew :inmemory-java:test     # 1단계: 단일 JVM, Java
./gradlew :inmemory-kotlin:test   # 2단계: 단일 JVM, Kotlin + 코루틴
./gradlew :infra-java:test        # 3단계: 서버 2대 + MySQL · Redis, Java (Docker 필요)
./gradlew :infra-kotlin:test      # 4단계: 서버 2대 + MySQL · Redis, Kotlin (Docker 필요)

# 5단계: 가상 스레드
./gradlew :inmemory-java:test --tests "hyujik.concurrent.VirtualThreadPinningTest"   # 고정 실험 (JDK 21)
./gradlew :inmemory-java:testOnJdk25                                                # 같은 고정 실험을 JDK 25에서
./gradlew :infra-java:test --tests "hyujik.concurrent.infra.VirtualThreadServerExperimentTest"   # 커넥션 풀 실험 (Docker 필요)

# 전체 실험 + JDK 25 비교까지
./gradlew check

# 테스트 하나만
./gradlew :inmemory-java:test --tests "hyujik.concurrent.StockTest"
```

MySQL · Redis 실험(3 · 4 · 5단계)이 끝나면 결과 표가 콘솔에 출력되고, `infra-*/build/reports/experiments/*.md` 파일로도 저장됩니다. 단일 JVM 실험의 측정값은 테스트 리포트(`inmemory-*/build/reports/tests/*/index.html`)의 표준 출력에 남습니다.

## 10. 프로젝트 구조

```
.
├── inmemory-java/        1단계: 단일 JVM (Java) + 5단계: 가상 스레드 고정
│   └── src
│       ├── main/java/hyujik/concurrent
│       │   ├── product/      재고: 제어 없음, synchronized, ReentrantLock, AtomicInteger
│       │   ├── coupon/       선착순 쿠폰: AtomicInteger CAS
│       │   ├── payment/      결제, 저장소, PG 지연 흉내
│       │   ├── service/      결제 멱등성: 보호 없음, synchronized, ReentrantLock,
│       │   │                 computeIfAbsent, compute, BlockingQueue + 워커
│       │   └── virtualthread/ 재고 예약: 락 안에서 외부 API 호출 (synchronized, ReentrantLock)
│       └── test/java/hyujik/concurrent
│           ├── ConcurrencyTestHelper.java   동시 요청 헬퍼
│           ├── StockTest.java · CouponTest.java · PaymentIdempotencyTest.java
│           └── VirtualThreadPinningTest.java   가상 스레드 고정 (JDK 21 · 25)
├── inmemory-kotlin/      2단계: 1단계와 같은 구성 + MutexProduct, GetOrPutPaymentService, CoroutineLockTest
├── infra-java/           3단계: 서버 2대 + MySQL · Redis (Java) + 5단계: 가상 스레드와 커넥션 풀
│   └── src
│       ├── main/java/hyujik/concurrent/infra
│       │   ├── stock/        재고 전략: 락 없음, synchronized, @Transactional + synchronized,
│       │   │                 비관적 락, 낙관적 락, 조건부 UPDATE, 네임드 락, 스핀 락, Redisson, Lua
│       │   ├── payment/      멱등성 전략: JVM 캐시, 조회 후 저장, DB 유일성 제약, Redis SET NX
│       │   ├── lock/         MySQL 네임드 락(전용 커넥션 풀), Redis 스핀 락
│       │   ├── virtualthread/ 10ms 쿼리, 세마포어로 DB 동시 실행 수 제한
│       │   └── config/       Redisson 클라이언트
│       ├── main/resources/schema.sql      테이블과 제약 조건
│       └── test/java/hyujik/concurrent/infra
│           ├── StockLockExperimentTest.java · PaymentIdempotencyExperimentTest.java
│           ├── VirtualThreadServerExperimentTest.java
│           └── support/      컨테이너, 서버 2대 띄우기, 동시 요청, 결과 표
└── infra-kotlin/         4단계: 3단계와 같은 실험 (Kotlin)
```

| 구분 | 버전 |
|---|---|
| Java | 21 (5단계 비교용 25) |
| Kotlin | 2.2.21, kotlinx-coroutines 1.10.2 |
| Spring Boot | 3.5.7 (Spring Data JPA, Spring Data Redis) |
| Redisson | 3.52.0 |
| 커넥션 풀 · DB 드라이버 | HikariCP 6.3.3, MySQL Connector/J 9.4.0 |
| 테스트 | JUnit 5, AssertJ, Testcontainers 1.21 |
| 인프라 (컨테이너) | MySQL 8.0, Redis 7.0 |
| 빌드 | Gradle 8.14.3 (wrapper 포함) |

## 11. 한계와 다음 단계

**이 실험이 보여 주지 않는 것**

- 시간은 로컬 PC 한 대(Apple Silicon 10코어, Docker Desktop)에서 잰 값입니다. 처리량을 재는 벤치마크(JMH, k6, nGrinder)가 아니므로 절대값보다 순서와 배수를 보세요.
- 서버 2대는 한 JVM 안의 Spring 컨텍스트 2개로 흉내 냈습니다. 락, 캐시, 커넥션 풀, Redis 클라이언트는 따로지만, 서버 사이의 네트워크 지연, 프로세스 장애, GC 멈춤은 없습니다.
- MySQL과 Redis는 각각 1대입니다. Redis 장애 조치 중 락이 사라지는 문제, 여러 Redis 노드에 락을 거는 Redlock, 락이 만료된 뒤에도 작업이 계속되는 문제(펜싱 토큰)는 다루지 않았습니다.
- MySQL 기본 격리 수준(REPEATABLE READ)에서 실험했습니다.
- 5단계 서버 실험은 실제 Tomcat이 아니라 실행기(플랫폼 스레드 200개, 요청마다 가상 스레드)로 요청 처리 방식을 흉내 냈습니다.
- 가상 스레드 고정 실험은 캐리어를 4개로 고정했습니다. 캐리어가 많으면 밀리는 시간은 줄지만(10개일 때 약 250ms) 현상은 같습니다.

**다음에 해 볼 것**

- [ ] 실제 프로세스 2개를 띄우고 부하 도구(k6 등)로 처리량 · 응답 시간 측정
- [ ] 락을 잡은 서버가 죽는 상황, Redis 재시작 같은 장애 주입
- [ ] 메시지 큐(Kafka 파티션 키)로 같은 상품 요청을 한 줄로 세우는 방식과 비교
- [x] 가상 스레드(Java 21 · 25)에서 `synchronized`와 `ReentrantLock` 비교 → 5단계
- [ ] 교착 상태: 락 순서가 엇갈린 주문, 스레드 풀 기아, 커넥션 풀 고갈
- [ ] Lincheck · jcstress로 스레드 실행 순서를 체계적으로 바꿔 가며 검증
