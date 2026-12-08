package nmk_backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SupplierCreateRequest(
        @NotBlank @Size(max = 200) String name,
        @Size(max = 120) String contactName,
        @NotBlank @Size(max = 30) String phone,
        @Email @Size(max = 160) String email,
        @Size(max = 500) String address,
        @Size(max = 20) String gstin,
        @Size(max = 120) String paymentTerms,
        @Size(max = 120) String bankName,
        @Size(max = 160) String bankAccountName,
        @Size(max = 40) String bankAccountNumber,
        @Size(max = 20) String bankIfsc,
        @Size(max = 1000) String notes
) {
    public SupplierCreateRequest {
        name = name == null ? null : name.trim();
        phone = phone == null ? null : phone.trim();
        contactName = optional(contactName);
        email = optional(email);
        address = optional(address);
        gstin = optional(gstin);
        paymentTerms = optional(paymentTerms);
        bankName = optional(bankName);
        bankAccountName = optional(bankAccountName);
        bankAccountNumber = optional(bankAccountNumber);
        bankIfsc = optional(bankIfsc);
        notes = optional(notes);
    }

    private static String optional(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }

    public SupplierCreateRequest(String name, String contactName, String phone, String email, String address) {
        this(name, contactName, phone, email, address, null, null, null, null, null, null, null);
    }
}