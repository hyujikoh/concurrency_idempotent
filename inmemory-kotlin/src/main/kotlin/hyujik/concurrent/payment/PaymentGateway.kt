package hyujik.concurrent.payment

/**
 * 외부 결제 대행사(PG) 승인 호출을 흉내 냅니다.
 * "이미 처리했는지 확인"과 "결제 저장" 사이의 시간을 만들어 race condition이 안정적으로 드러나게 합니다.
 */
object PaymentGateway {
    fun approve() = Thread.sleep(1)
}
