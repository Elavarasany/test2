package nmk_backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AdminLocationCreateRequest(
        @NotBlank
        @Size(max = 40)
        @Pattern(regexp = "^[A-Za-z0-9_-]{2,40}$", message = "Location code must be 2-40 letters, numbers, hyphens or underscores")
        String code,

        @NotBlank
        @Size(max = 150)
        String name,

        @Size(max = 1000)
        String address
) {
}
