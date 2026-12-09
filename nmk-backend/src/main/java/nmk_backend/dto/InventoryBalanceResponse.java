package nmk_backend.dto;

import nmk_backend.entity.InventoryBalance;
import nmk_backend.entity.Product;

import java.time.LocalDateTime;

public record InventoryBalanceResponse(
        Long locationId,
        Long variantId,
        Long productId,
        String sku,
        String variantName,
        String productStatus,
        LocalDateTime archivedAt,
        int onHandQuantity,
        int reservedQuantity,
        int availableQuantity,
        int reorderLevel,
        java.math.BigDecimal averageUnitCost,
        boolean costInitialized,
        java.math.BigDecimal inventoryValue
) {
    public static InventoryBalanceResponse from(InventoryBalance balance) {
        Product product = balance.getVariant().getProduct();
        String status = product.getArchivedAt() != null
                ? "ARCHIVED"
                : product.isActive() ? "ACTIVE" : "INACTIVE";
        return new InventoryBalanceResponse(
                balance.getLocation().getId(),
                balance.getVariant().getId(),
                product.getId(),
                balance.getVariant().getSku(),
                balance.getVariant().getVariantName(),
                status,
                product.getArchivedAt(),
                balance.getOnHandQuantity(),
                balance.getReservedQuantity(),
                balance.getAvailableQuantity(),
                balance.getReorderLevel(),
                balance.getAverageUnitCost(),
                balance.getCostInitialized(),
                balance.getCostInitialized() && balance.getAverageUnitCost() != null
                        ? balance.getAverageUnitCost().multiply(java.math.BigDecimal.valueOf(balance.getOnHandQuantity()))
                            .setScale(2, java.math.RoundingMode.HALF_UP)
                        : null
        );
    }
}
