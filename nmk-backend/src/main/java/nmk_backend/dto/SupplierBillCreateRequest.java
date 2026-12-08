package nmk_backend.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record SupplierBillCreateRequest(
        Long supplierId,
        Long purchaseOrderId,
        String invoiceNumber,
        LocalDate invoiceDate,
        LocalDate dueDate,
        BigDecimal amount,
        String billType,
        String idempotencyKey,
        Long locationId,
        Long directGoodsReceiptId,
        BigDecimal cgst,
        BigDecimal sgst,
        BigDecimal igst,
        BigDecimal discount,
        BigDecimal charges,
        String attachmentUrl,
        String billTypeLabel
) {
    public SupplierBillCreateRequest(Long supplierId, Long purchaseOrderId, String invoiceNumber,
            LocalDate invoiceDate, LocalDate dueDate, BigDecimal amount, String billType, String idempotencyKey) {
        this(supplierId, purchaseOrderId, invoiceNumber, invoiceDate, dueDate, amount, billType,
                idempotencyKey, null, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, null, null);
    }
}