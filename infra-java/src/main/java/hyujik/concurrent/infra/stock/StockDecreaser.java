package hyujik.concurrent.infra.stock;

/**
 * 재고 차감 전략. 실험에서 전략마다 같은 요청을 보내 결과를 비교한다.
 */
public interface StockDecreaser {

    /**
     * @return 차감에 성공하면 true, 재고가 부족하면 false
     */
    boolean decrease(long productId, int quantity);
}
