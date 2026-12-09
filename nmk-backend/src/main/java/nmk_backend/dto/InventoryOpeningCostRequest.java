package nmk_backend.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public class InventoryOpeningCostRequest {
    @NotNull @Positive
    private Long locationId;
    @NotNull @Positive
    private Long variantId;
    @NotNull @DecimalMin("0.0001") @Digits(integer = 10, fraction = 4)
    private BigDecimal unitCost;
    @NotBlank @Size(max = 150)
    private String idempotencyKey;
    @NotBlank @Size(max = 500)
    private String reason;

    public Long getLocationId() { return locationId; }
    public void setLocationId(Long value) { locationId = value; }
    public Long getVariantId() { return variantId; }
    public void setVariantId(Long value) { variantId = value; }
    public BigDecimal getUnitCost() { return unitCost; }
    public void setUnitCost(BigDecimal value) { unitCost = value; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String value) { idempotencyKey = value; }
    public String getReason() { return reason; }
    public void setReason(String value) { reason = value; }
}
