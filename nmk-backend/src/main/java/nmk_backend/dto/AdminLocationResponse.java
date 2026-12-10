package nmk_backend.dto;

import nmk_backend.entity.InventoryLocation;

public record AdminLocationResponse(
        Long id,
        String code,
        String name,
        String address,
        boolean active
) {
    public static AdminLocationResponse from(InventoryLocation location) {
        return new AdminLocationResponse(
                location.getId(),
                location.getCode(),
                location.getName(),
                location.getAddressSnapshot(),
                location.isActive()
        );
    }
}
