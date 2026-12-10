package nmk_backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DispatchOrderRequest(
        @NotBlank @Size(max = 2048) String trackingUrl,
        boolean confirmTrackingUrlChange
) {}
