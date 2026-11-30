package nmk_backend.dto;

import nmk_backend.entity.Supplier;
import java.time.LocalDateTime;

public record SupplierResponse(
        Long id, String name, String contactName, String phone, String email, String address,
        String gstin, String paymentTerms, String bankName, String bankAccountName,
        String bankAccountNumber, String bankIfsc, String notes, boolean active, LocalDateTime createdAt
) {
    public static SupplierResponse from(Supplier supplier) {
        return new SupplierResponse(
                supplier.getId(), supplier.getName(), supplier.getContactName(), supplier.getPhone(),
                supplier.getEmail(), supplier.getAddress(), supplier.getGstin(), supplier.getPaymentTerms(),
                supplier.getBankName(), supplier.getBankAccountName(), supplier.getBankAccountNumber(),
                supplier.getBankIfsc(), supplier.getNotes(), supplier.isActive(), supplier.getCreatedAt()
        );
    }
}