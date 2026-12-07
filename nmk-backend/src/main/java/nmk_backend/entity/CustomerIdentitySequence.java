package nmk_backend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "customer_identity_sequence")
public class CustomerIdentitySequence {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "TINYINT")
    private Byte id;

    @Column(name = "next_value", nullable = false)
    private Integer nextValue;

    public Byte getId() { return id; }
    public void setId(Byte id) { this.id = id; }
    public Integer getNextValue() { return nextValue; }
    public void setNextValue(Integer nextValue) { this.nextValue = nextValue; }
}
