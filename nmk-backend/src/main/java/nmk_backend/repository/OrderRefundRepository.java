package nmk_backend.repository;

import nmk_backend.entity.OrderRefund;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OrderRefundRepository extends JpaRepository<OrderRefund, Long> {
    Optional<OrderRefund> findByRazorpayRefundId(String refundId);

    @Query(value = "SELECT * FROM order_refunds WHERE razorpay_refund_id = :refundId FOR UPDATE", nativeQuery = true)
    Optional<OrderRefund> findByRazorpayRefundIdForUpdate(@Param("refundId") String refundId);

    @Query(value = "SELECT * FROM order_refunds WHERE request_idempotency_key = :key FOR UPDATE", nativeQuery = true)
    Optional<OrderRefund> findByRequestIdempotencyKeyForUpdate(@Param("key") String key);

    @Query(value = """
            SELECT *
            FROM order_refunds
            WHERE razorpay_payment_id = :paymentId
              AND receipt = :receipt
            FOR UPDATE
            """, nativeQuery = true)
    Optional<OrderRefund> findByRazorpayPaymentIdAndReceiptForUpdate(
            @Param("paymentId") String paymentId, @Param("receipt") String receipt);

    Optional<OrderRefund> findByRequestIdempotencyKey(String key);

    @Query("SELECT refund FROM OrderRefund refund WHERE refund.order.id = :orderId ORDER BY refund.createdAt DESC")
    java.util.List<OrderRefund> findByOrderIdOrderByCreatedAtDesc(@Param("orderId") Long orderId);

    @Query("""
            SELECT COALESCE(SUM(refund.amountPaise), 0)
            FROM OrderRefund refund
            WHERE refund.order.id = :orderId
              AND refund.status = 'PROCESSED'
            """)
    Long sumProcessedAmountPaiseByOrderId(@Param("orderId") Long orderId);

    @Query("""
            SELECT COALESCE(SUM(refund.amountPaise), 0)
            FROM OrderRefund refund
            WHERE refund.order.id = :orderId
              AND refund.status IN ('PENDING', 'PROCESSED')
            """)
    Long sumActiveAmountPaiseByOrderId(@Param("orderId") Long orderId);
}
