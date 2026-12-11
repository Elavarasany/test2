package nmk_backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "customers", uniqueConstraints = {
        @UniqueConstraint(name = "uk_customers_mobile_normalized", columnNames = "mobile_normalized")
}, indexes = {
        @Index(name = "idx_customers_name", columnList = "name")
})
public class Customer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 150)
    private String name;

    // Legacy local databases may still contain a required customer_name column.
    // Keep it synchronized with name until those schemas are fully normalized.
    @Column(name = "customer_name", length = 150)
    private String customerName;

    @Column(length = 254)
    private String email;

    @Column(name = "mobile_number", length = 30)
    private String mobileNumber;

    @Column(name = "mobile_normalized", length = 20, unique = true)
    private String mobileNormalized;

    @Column(name = "age")
    private Integer age;

    @Column(name = "gender", length = 40)
    private String gender;

    @Column(name = "profession", length = 100)
    private String profession;

    @Column(name = "address", length = 1000)
    private String address;

    @Column(name = "eye_power_profile", columnDefinition = "TEXT")
    private String eyePowerProfile;

    @Column(name = "additional_description", columnDefinition = "TEXT")
    private String additionalDescription;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() { updatedAt = LocalDateTime.now(); }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) {
        this.name = name;
        this.customerName = name;
    }
    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getMobileNumber() { return mobileNumber; }
    public void setMobileNumber(String mobileNumber) { this.mobileNumber = mobileNumber; }
    public String getMobileNormalized() { return mobileNormalized; }
    public void setMobileNormalized(String mobileNormalized) { this.mobileNormalized = mobileNormalized; }
    public Integer getAge() { return age; }
    public void setAge(Integer age) { this.age = age; }
    public String getGender() { return gender; }
    public void setGender(String gender) { this.gender = gender; }
    public String getProfession() { return profession; }
    public void setProfession(String profession) { this.profession = profession; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getEyePowerProfile() { return eyePowerProfile; }
    public void setEyePowerProfile(String eyePowerProfile) { this.eyePowerProfile = eyePowerProfile; }
    public String getAdditionalDescription() { return additionalDescription; }
    public void setAdditionalDescription(String additionalDescription) { this.additionalDescription = additionalDescription; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}