package nmk_backend.dto;

import java.time.LocalDateTime;

/**
 * Supplier details safe for procurement staff who do not have administrator access.
 * Bank account and payment-routing fields are intentionally omitted.
 */
public record SupplierDirectoryResponse(
        Long id,
        String name,
        String contactName,
        String phone,
        String email,
        String address,
        String gstin,
        String paymentTerms,
        boolean active,
        LocalDateTime createdAt
) {
    public static SupplierDirectoryResponse from(SupplierResponse supplier) {
        return new SupplierDirectoryResponse(
                supplier.id(), supplier.name(), supplier.contactName(), supplier.phone(),
                supplier.email(), supplier.address(), supplier.gstin(), supplier.paymentTerms(),
                supplier.active(), supplier.createdAt()
        );
    }
}
