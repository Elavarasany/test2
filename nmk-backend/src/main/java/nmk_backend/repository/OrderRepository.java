
package nmk_backend.repository;

import nmk_backend.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;


import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    @EntityGraph(attributePaths = "items")
    Optional<Order> findByTrackingToken(String trackingToken);

    long countByCustomer_Id(Long customerId);

    List<Order> findByCustomer_IdOrderByOrderDateDesc(Long customerId);



    @Query("""
        SELECT o
        FROM Order o
        WHERE o.paymentCreationStatus IN :paymentCreationStatuses
          AND o.paymentStatus = :paymentStatus
          AND o.stockReserved = true
          AND o.orderDate < :orderDate
          AND o.reservationExpiresAt IS NOT NULL
          AND o.reservationExpiresAt <= :now
    """)
    Page<Order> findExpiredStalePaymentCreations(
            @Param("paymentCreationStatuses") List<String> paymentCreationStatuses,
            @Param("paymentStatus") String paymentStatus,
            @Param("orderDate") LocalDateTime orderDate,
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    @Query("""
        SELECT o.id
        FROM Order o
        WHERE o.stockReserved = true
          AND o.paymentStatus = 'PENDING'
          AND o.orderStatus = 'PENDING'
          AND o.paymentCreationStatus = 'NOT_STARTED'
          AND o.reservationExpiresAt IS NOT NULL
          AND o.reservationExpiresAt <= :now
        ORDER BY o.reservationExpiresAt ASC, o.id ASC
    """)
    Page<Long> findExpiredUnstartedReservationIds(
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    @Query("""
        SELECT o.id
        FROM Order o
        WHERE o.stockReserved = true
          AND o.paymentStatus = 'PENDING'
          AND o.orderStatus = 'PENDING'
          AND o.paymentCreationStatus = 'CREATED'
          AND o.razorpayOrderId IS NOT NULL
          AND o.reservationExpiresAt IS NOT NULL
          AND o.reservationExpiresAt <= :now
        ORDER BY o.reservationExpiresAt ASC, o.id ASC
    """)
    Page<Long> findExpiredCreatedReservationIds(
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    @Query("""
        SELECT o.id
        FROM Order o
        WHERE o.stockReserved = true
          AND o.paymentStatus = 'PENDING'
          AND o.orderStatus = 'PENDING'
          AND o.paymentCreationStatus = 'IN_PROGRESS'
          AND o.razorpayOrderId IS NULL
          AND o.razorpayPaymentId IS NULL
          AND o.reservationExpiresAt IS NOT NULL
          AND o.reservationExpiresAt <= :now
        ORDER BY o.reservationExpiresAt ASC, o.id ASC
    """)
    Page<Long> findExpiredInProgressReservationIds(
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    @EntityGraph(attributePaths = "items")
    Optional<Order> findByCheckoutIdempotencyKey(String checkoutIdempotencyKey);

    @Query(value = """
        SELECT *
        FROM customer_orders
        WHERE checkout_idempotency_key = :checkoutKey
        FOR UPDATE
        """, nativeQuery = true)
    Optional<Order> findByCheckoutIdempotencyKeyForUpdate(
            @Param("checkoutKey") String checkoutIdempotencyKey
    );

    Optional<Order> findByRazorpayOrderId(String razorpayOrderId);

    Optional<Order> findByRazorpayPaymentId(String razorpayPaymentId);

    @Query(value = """
        SELECT *
        FROM customer_orders
        WHERE razorpay_payment_id = :razorpayPaymentId
        FOR UPDATE
        """, nativeQuery = true)
    Optional<Order> findByRazorpayPaymentIdForUpdate(
            @Param("razorpayPaymentId") String razorpayPaymentId
    );

    @Query(value = """
        SELECT *
        FROM customer_orders
        WHERE razorpay_order_id = :razorpayOrderId
        FOR UPDATE
        """, nativeQuery = true)
    Optional<Order> findByRazorpayOrderIdForUpdate(
            @Param("razorpayOrderId") String razorpayOrderId
    );
    @Query(value = """
        SELECT *
        FROM customer_orders
        WHERE id = :id
        FOR UPDATE
        """, nativeQuery = true)
    Optional<Order> findByIdForUpdate(
            @Param("id") Long id
    );

    @Query("""
        SELECT DISTINCT o
        FROM Order o
        LEFT JOIN FETCH o.items
        ORDER BY o.orderDate DESC
    """)
    List<Order> findAllWithItems();

    @Query(value = """
        SELECT o.id
        FROM customer_orders o
        WHERE (:searchTerm IS NULL
               OR CAST(o.id AS CHAR) LIKE CONCAT('%', :searchTerm, '%')
               OR LOWER(COALESCE(o.customer_name, '')) LIKE CONCAT('%', LOWER(:searchTerm), '%')
               OR LOWER(COALESCE(o.email, '')) LIKE CONCAT('%', LOWER(:searchTerm), '%')
               OR COALESCE(o.phone, '') LIKE CONCAT('%', :searchTerm, '%')
               OR (LENGTH(REGEXP_REPLACE(:searchTerm, '[^0-9]', '')) >= 4
                   AND REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')
                       LIKE CONCAT('%', REGEXP_REPLACE(:searchTerm, '[^0-9]', ''), '%')))
          AND (:orderId IS NULL OR o.id = :orderId)
          AND (:status IS NULL OR UPPER(COALESCE(o.order_status, 'PENDING')) = :status)
          AND (:startDate IS NULL OR o.order_date >= :startDate)
          AND (:endDate IS NULL OR o.order_date < :endDate)
        ORDER BY o.order_date DESC, o.id DESC
        """,
        countQuery = """
        SELECT COUNT(o.id)
        FROM customer_orders o
        WHERE (:searchTerm IS NULL
               OR CAST(o.id AS CHAR) LIKE CONCAT('%', :searchTerm, '%')
               OR LOWER(COALESCE(o.customer_name, '')) LIKE CONCAT('%', LOWER(:searchTerm), '%')
               OR LOWER(COALESCE(o.email, '')) LIKE CONCAT('%', LOWER(:searchTerm), '%')
               OR COALESCE(o.phone, '') LIKE CONCAT('%', :searchTerm, '%')
               OR (LENGTH(REGEXP_REPLACE(:searchTerm, '[^0-9]', '')) >= 4
                   AND REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', '')
                       LIKE CONCAT('%', REGEXP_REPLACE(:searchTerm, '[^0-9]', ''), '%')))
          AND (:orderId IS NULL OR o.id = :orderId)
          AND (:status IS NULL OR UPPER(COALESCE(o.order_status, 'PENDING')) = :status)
          AND (:startDate IS NULL OR o.order_date >= :startDate)
          AND (:endDate IS NULL OR o.order_date < :endDate)
        """,
        nativeQuery = true)
    Page<Long> findFilteredOrderIds(
            @Param("searchTerm") String searchTerm,
            @Param("orderId") Long orderId,
            @Param("status") String status,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate,
            Pageable pageable
    );

    @Query("""
        SELECT COUNT(o)
        FROM Order o
        WHERE UPPER(COALESCE(o.paymentStatus, '')) IN ('PAID', 'REFUNDED')
           OR o.razorpayOrderId IS NOT NULL
           OR o.razorpayPaymentId IS NOT NULL
           OR o.stockReserved = true
           OR UPPER(COALESCE(o.paymentCreationStatus, '')) IN ('IN_PROGRESS', 'CREATED')
        """)
    long countOrdersWithFinancialOrReservationState();

    @Query("SELECT o.id FROM Order o")
    Page<Long> findAllOrderIds(Pageable pageable);

    @Query("""
        SELECT DISTINCT o
        FROM Order o
        LEFT JOIN FETCH o.items
        WHERE o.id IN :ids
    """)
    List<Order> findWithItemsByIdIn(@Param("ids") List<Long> ids);

    @Query(
            value = """
                SELECT
                    COALESCE(NULLIF(LOWER(TRIM(o.email)), ''), o.phone) AS customerKey,
                    MAX(o.customerName) AS customerName,
                    MAX(o.email) AS email,
                    MAX(o.phone) AS phone,
                    COUNT(o.id) AS totalOrders,
                    COALESCE(SUM(CASE WHEN UPPER(o.paymentStatus) = 'PAID'
                                      THEN o.totalAmount ELSE 0.00 END), 0.00) AS totalSpent
                FROM Order o
                GROUP BY COALESCE(NULLIF(LOWER(TRIM(o.email)), ''), o.phone)
                ORDER BY MAX(o.orderDate) DESC,
                         COALESCE(NULLIF(LOWER(TRIM(o.email)), ''), o.phone) ASC
                """,
            countQuery = """
                SELECT COUNT(DISTINCT COALESCE(NULLIF(LOWER(TRIM(o.email)), ''), o.phone))
                FROM Order o
                """
    )
    Page<CustomerOrderSummaryProjection> findCustomerSummaries(Pageable pageable);

    @Query(
            value = """
                SELECT o.id
                FROM Order o
                WHERE (:email IS NOT NULL AND LOWER(TRIM(o.email)) = :email)
                   OR (:email IS NULL AND o.phone = :phone)
                """,
            countQuery = """
                SELECT COUNT(o)
                FROM Order o
                WHERE (:email IS NOT NULL AND LOWER(TRIM(o.email)) = :email)
                   OR (:email IS NULL AND o.phone = :phone)
                """
    )
    Page<Long> findCustomerOrderIds(
            @Param("email") String email,
            @Param("phone") String phone,
            Pageable pageable
    );

    @Query(value = """
        SELECT o.id
        FROM customer_orders o
        WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = :lastTen
        ORDER BY o.order_date DESC, o.id DESC
        """,
        countQuery = """
        SELECT COUNT(o.id)
        FROM customer_orders o
        WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = :lastTen
        """,
        nativeQuery = true)
    Page<Long> findCustomerOrderIdsByPhoneLastTen(
            @Param("lastTen") String lastTen,
            Pageable pageable
    );

    @Query(value = """
        SELECT o.id
        FROM customer_orders o
        WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = :lastTen
          AND o.inventory_location_id IN (:locationIds)
        ORDER BY o.order_date DESC, o.id DESC
        """,
        countQuery = """
        SELECT COUNT(o.id)
        FROM customer_orders o
        WHERE RIGHT(REGEXP_REPLACE(COALESCE(o.phone, ''), '[^0-9]', ''), 10) = :lastTen
          AND o.inventory_location_id IN (:locationIds)
        """,
        nativeQuery = true)
    Page<Long> findCustomerOrderIdsByPhoneLastTenAndLocationIdIn(
            @Param("lastTen") String lastTen,
            @Param("locationIds") List<Long> locationIds,
            Pageable pageable
    );

    @Query("""
        SELECT DISTINCT o
        FROM Order o
        LEFT JOIN FETCH o.items
        WHERE o.stockReserved = true
          AND o.reservationExpiresAt <= :now
          AND o.paymentStatus = 'PENDING'
    """)
    List<Order> findExpiredReservations(
            @Param("now") LocalDateTime now
    );
    @Query("""
    SELECT o.id
    FROM Order o
    WHERE o.stockReserved = true
      AND o.reservationExpiresAt <= :now
      AND o.paymentStatus = 'PENDING'
    ORDER BY o.reservationExpiresAt ASC
""")
    List<Long> findExpiredReservationIds(
            @Param("now") LocalDateTime now
    );
}
