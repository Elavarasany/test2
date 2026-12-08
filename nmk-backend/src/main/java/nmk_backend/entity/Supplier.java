package nmk_backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "suppliers", uniqueConstraints = @UniqueConstraint(name = "uk_suppliers_name", columnNames = "name"))
public class Supplier {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "contact_name", length = 120)
    private String contactName;

    @Column(nullable = false, length = 30)
    private String phone;

    @Column(length = 160)
    private String email;

    @Column(length = 500)
    private String address;

    @Column(length=20) private String gstin;
    @Column(name="payment_terms", length=120) private String paymentTerms;
    @Column(name="bank_name", length=120) private String bankName;
    @Column(name="bank_account_name", length=160) private String bankAccountName;
    @Column(name="bank_account_number", length=40) private String bankAccountNumber;
    @Column(name="bank_ifsc", length=20) private String bankIfsc;
    @Column(length=1000) private String notes;
    @Column(nullable=false) private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() { if (createdAt == null) createdAt = LocalDateTime.now(); }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String value) { name = value; }
    public String getContactName() { return contactName; }
    public void setContactName(String value) { contactName = value; }
    public String getPhone() { return phone; }
    public void setPhone(String value) { phone = value; }
    public String getEmail() { return email; }
    public void setEmail(String value) { email = value; }
    public String getAddress() { return address; }
    public void setAddress(String value) { address = value; }
    public String getGstin(){return gstin;} public void setGstin(String v){gstin=v;}
    public String getPaymentTerms(){return paymentTerms;} public void setPaymentTerms(String v){paymentTerms=v;}
    public String getBankName(){return bankName;} public void setBankName(String v){bankName=v;}
    public String getBankAccountName(){return bankAccountName;} public void setBankAccountName(String v){bankAccountName=v;}
    public String getBankAccountNumber(){return bankAccountNumber;} public void setBankAccountNumber(String v){bankAccountNumber=v;}
    public String getBankIfsc(){return bankIfsc;} public void setBankIfsc(String v){bankIfsc=v;}
    public String getNotes(){return notes;} public void setNotes(String v){notes=v;}
    public boolean isActive() { return active; }
    public void setActive(boolean value) { active = value; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}