
package nmk_backend.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record AdminOrderResponse(
        Long id,
        String customerId,
        String customerName,
        String email,
        String phone,
        String address,
        String city,
        String state,
        String pincode,
        BigDecimal totalAmount,
        String paymentStatus,
        String refundStatus,
        String paymentCreationStatus,
        String orderStatus,
        boolean stockReserved,
        String razorpayOrderId,
        String razorpayPaymentId,
        String courierName,
        String trackingNumber,
        LocalDateTime shippedAt,
        String trackingToken,
        LocalDateTime orderDate,
        boolean whatsappOptIn,
        List<AdminOrderItemResponse> items
) {}
