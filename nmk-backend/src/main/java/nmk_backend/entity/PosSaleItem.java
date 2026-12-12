
package nmk_backend.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;

@Entity
@Table(
        name = "pos_sale_items",
        indexes = {
                @Index(name = "idx_pos_sale_items_sale", columnList = "sale_id"),
                @Index(name = "idx_pos_sale_items_product", columnList = "product_id"),
                @Index(name = "idx_pos_sale_items_variant", columnList = "variant_id")
        }
)
public class PosSaleItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sale_id", nullable = false)
    private PosSale sale;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "variant_id", nullable = false)
    private Long variantId;

    @Column(name = "sku", length = 100)
    private String sku;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(name = "variant_name", length = 255)
    private String variantName;

    @Column(name = "variant_attributes_json", columnDefinition = "TEXT")
    private String variantAttributesJson;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "line_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal lineTotal;

    @Column(name = "unit_cost_snapshot", precision = 14, scale = 4)
    private BigDecimal unitCostSnapshot;

    @Column(name = "sale_type", nullable = false, length = 30)
    private String saleType = "FRAME_AND_LENS";

    @Column(name = "lens_details_json", columnDefinition = "TEXT")
    private String lensDetailsJson;

    @Column(name = "prescription_type", length = 50)
    private String prescriptionType;

    @Column(name = "lens_type", length = 100)
    private String lensType;

    @Column(name = "photochromic")
    private Boolean photochromic;

    @Column(name = "prescription_json", columnDefinition = "TEXT")
    private String prescriptionJson;

    public Long getId() {
        return id;
    }

    public PosSale getSale() {
        return sale;
    }

    public void setSale(PosSale sale) {
        this.sale = sale;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public Long getVariantId() {
        return variantId;
    }

    public void setVariantId(Long variantId) {
        this.variantId = variantId;
    }

    public String getSku() {
        return sku;
    }

    public void setSku(String sku) {
        this.sku = sku;
    }

    public String getProductName() {
        return productName;
    }

    public void setProductName(String productName) {
        this.productName = productName;
    }

    public String getVariantName() {
        return variantName;
    }

    public void setVariantName(String variantName) {
        this.variantName = variantName;
    }

    public String getVariantAttributesJson() {
        return variantAttributesJson;
    }

    public void setVariantAttributesJson(String variantAttributesJson) {
        this.variantAttributesJson = variantAttributesJson;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public void setUnitPrice(BigDecimal unitPrice) {
        this.unitPrice = unitPrice;
    }

    public BigDecimal getUnitCostSnapshot() { return unitCostSnapshot; }
    public void setUnitCostSnapshot(BigDecimal value) { unitCostSnapshot = value; }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }

    public void setLineTotal(BigDecimal lineTotal) {
        this.lineTotal = lineTotal;
    }

    public String getSaleType() { return saleType; }
    public void setSaleType(String value) { saleType = value; }
    public String getLensDetailsJson() { return lensDetailsJson; }
    public void setLensDetailsJson(String value) { lensDetailsJson = value; }

    public String getPrescriptionType() { return prescriptionType; }
    public void setPrescriptionType(String prescriptionType) { this.prescriptionType = prescriptionType; }
    public String getLensType() { return lensType; }
    public void setLensType(String lensType) { this.lensType = lensType; }
    public Boolean getPhotochromic() { return photochromic; }
    public void setPhotochromic(Boolean photochromic) { this.photochromic = photochromic; }
    public String getPrescriptionJson() { return prescriptionJson; }
    public void setPrescriptionJson(String prescriptionJson) { this.prescriptionJson = prescriptionJson; }
}
