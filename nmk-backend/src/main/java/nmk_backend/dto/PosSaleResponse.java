package nmk_backend.dto;

import nmk_backend.entity.PosPayment;
import nmk_backend.entity.PosSale;
import nmk_backend.entity.PosSaleItem;
import nmk_backend.dto.PrescriptionResponseSanitizer;

import java.math.BigDecimal;
import java.util.Map;
import java.time.LocalDateTime;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public record PosSaleResponse(
        Long id,
        String invoiceNumber,
        String customerName,
        String customerPhone,
        String customerId,
        Long locationId,
        Long shiftId,
        String cashierUsername,
        BigDecimal subtotal,
        BigDecimal discountAmount,
        BigDecimal grandTotal,
        BigDecimal balanceDue,
        BigDecimal walletAmountEarned,
        BigDecimal walletAmountRedeemed,
        String status,
        LocalDateTime createdAt,
        List<ItemResponse> items,
        List<PaymentResponse> payments
) {
    public static PosSaleResponse from(PosSale sale) {
        List<ItemResponse> items = sale.getItems().stream()
                .map(ItemResponse::from)
                .toList();

        List<PaymentResponse> payments = sale.getPayments().stream()
                .map(PaymentResponse::from)
                .toList();

        return new PosSaleResponse(
                sale.getId(),
                sale.getInvoiceNumber(),
                sale.getCustomerName(),
                sale.getCustomerPhone(),
                buildCustomerId(sale.getCustomerPhone()),
                sale.getLocationId(),
                sale.getShiftId(),
                sale.getCashierUsername(),
                sale.getSubtotal(),
                sale.getDiscountAmount(),
                sale.getGrandTotal(),
                sale.getBalanceDue(),
                sale.getWalletAmountEarned(),
                sale.getWalletAmountRedeemed(),
                sale.getStatus(),
                sale.getCreatedAt(),
                items,
                payments
        );
    }


    private static String buildCustomerId(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (digits.length() < 10) return null;
        String customerKey = digits.substring(digits.length() - 10);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(("NMK-CUSTOMER:" + customerKey).getBytes(StandardCharsets.UTF_8));
            int code = new java.math.BigInteger(1, digest)
                    .mod(java.math.BigInteger.valueOf(10_000)).intValue();
            return "NMK-" + String.format(java.util.Locale.ROOT, "%04d", code);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    public record ItemResponse(
            Long id,
            Long productId,
            Long variantId,
            String sku,
            String productName,
            String variantName,
            String variantAttributesJson,
            Integer quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String prescriptionType,
            String lensType,
            Boolean photochromic,
            Map<String, Object> prescription
    ) {
        private static ItemResponse from(PosSaleItem item) {
            return new ItemResponse(
                    item.getId(),
                    item.getProductId(),
                    item.getVariantId(),
                    item.getSku(),
                    item.getProductName(),
                    item.getVariantName(),
                    item.getVariantAttributesJson(),
                    item.getQuantity(),
                    item.getUnitPrice(),
                    item.getLineTotal(),
                    item.getPrescriptionType(),
                    item.getLensType(),
                    item.getPhotochromic(),
                    parsePrescription(item.getPrescriptionJson())
            );
        }

        private static Map<String, Object> parsePrescription(String value) {
            return PrescriptionResponseSanitizer.fromJson(value);
        }
    }

    public record PaymentResponse(
            String paymentMethod,
            BigDecimal amount,
            BigDecimal tenderedAmount,
            BigDecimal changeAmount,
            String transactionReference
    ) {
        private static PaymentResponse from(PosPayment payment) {
            return new PaymentResponse(
                    payment.getPaymentMethod(),
                    payment.getAmount(),
                    payment.getTenderedAmount(),
                    payment.getChangeAmount(),
                    payment.getTransactionReference()
            );
        }
    }
}
