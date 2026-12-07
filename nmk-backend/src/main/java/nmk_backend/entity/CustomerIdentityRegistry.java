package nmk_backend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "customer_identity_registry")
public class CustomerIdentityRegistry {

    @Id
    @Column(name = "customer_key", nullable = false, length = 10, columnDefinition = "CHAR(10)")
    private String customerKey;

    @Column(name = "customer_id", nullable = false, unique = true, length = 8, columnDefinition = "CHAR(8)")
    private String customerId;

    @Column(name = "created_at", nullable = false, columnDefinition = "TIMESTAMP")
    private LocalDateTime createdAt;

    public String getCustomerKey() { return customerKey; }
    public void setCustomerKey(String customerKey) { this.customerKey = customerKey; }
    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
