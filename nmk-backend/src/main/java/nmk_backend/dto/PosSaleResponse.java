package nmk_backend.dto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import nmk_backend.entity.PosPayment;
import nmk_backend.entity.PosSale;
import nmk_backend.entity.PosSaleItem;
import nmk_backend.dto.PrescriptionResponseSanitizer;

import java.math.BigDecimal;
import java.util.Map;
import java.time.LocalDateTime;
import java.util.List;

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
        String discountReason,
        BigDecimal grandTotal,
        BigDecimal balanceDue,
        BigDecimal walletAmountEarned,
        BigDecimal walletAmountRedeemed,
        String status,
        LocalDateTime createdAt,
        List<ItemResponse> items,
        List<PaymentResponse> payments
) {
    private static String normalizeCustomerPhone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        String value = phone.trim();
        if (!value.matches("[+0-9()\\s-]+")) return null;
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() == 10) return digits;
        if (digits.length() == 12 && digits.startsWith("91")) return digits.substring(2);
        return null;
    }

    public static PosSaleResponse from(PosSale sale) {
        return from(sale, Map.of());
    }

    public static PosSaleResponse from(PosSale sale, Map<Long, String> productCategories) {
        List<ItemResponse> items = sale.getItems().stream()
                .map(item -> ItemResponse.from(item, productCategories.get(item.getProductId())))
                .toList();

        List<PaymentResponse> payments = sale.getPayments().stream()
                .map(PaymentResponse::from)
                .toList();

        return new PosSaleResponse(
                sale.getId(),
                sale.getInvoiceNumber(),
                sale.getCustomerName(),
                normalizeCustomerPhone(sale.getCustomerPhone()),
                sale.getCustomerId(),
                sale.getLocationId(),
                sale.getShiftId(),
                sale.getCashierUsername(),
                sale.getSubtotal(),
                sale.getDiscountAmount(),
                sale.getDiscountReason(),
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



    public record ItemResponse(
            Long id,
            Long productId,
            Long variantId,
            String sku,
            String productName,
            String category,
            String variantName,
            String variantAttributesJson,
            Integer quantity,
            String saleType,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String prescriptionType,
            String lensType,
            Boolean photochromic,
            Map<String, Object> prescription,
            Map<String, Object> lensDetails
    ) {
        private static ItemResponse from(PosSaleItem item, String category) {
            return new ItemResponse(
                    item.getId(),
                    item.getProductId(),
                    item.getVariantId(),
                    item.getSku(),
                    item.getProductName(),
                    category,
                    item.getVariantName(),
                    item.getVariantAttributesJson(),
                    item.getQuantity(),
                    item.getSaleType(),
                    item.getUnitPrice(),
                    item.getLineTotal(),
                    item.getPrescriptionType(),
                    item.getLensType(),
                    item.getPhotochromic(),
                    parsePrescription(item.getPrescriptionJson()),
                    parseLensDetails(item.getLensDetailsJson())
            );
        }

        private static Map<String, Object> parsePrescription(String value) {
            return PrescriptionResponseSanitizer.fromJson(value);
        }

        private static Map<String, Object> parseLensDetails(String value) {
            if (value == null || value.isBlank()) return null;
            try {
                Map<String, Object> raw = new ObjectMapper().readValue(
                        value, new TypeReference<Map<String, Object>>() {});
                Map<String, Object> safe = new java.util.LinkedHashMap<>();
                for (String key : List.of("brand", "material", "index")) {
                    Object field = raw.get(key);
                    if (field instanceof String text && !text.isBlank()) {
                        int max = key.equals("index") ? 30 : 100;
                        safe.put(key, text.length() > max ? text.substring(0, max) : text);
                    }
                }
                return safe.isEmpty() ? null : safe;
            } catch (Exception ignored) {
                return null;
            }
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
