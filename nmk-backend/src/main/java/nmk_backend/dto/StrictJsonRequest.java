package nmk_backend.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/** Rejects misspelled or renamed JSON properties on externally supplied request DTOs. */
public abstract class StrictJsonRequest {

    @JsonAnySetter
    public void rejectUnknownProperty(String propertyName, Object value) {
        throw new IllegalArgumentException("Unknown request field: " + propertyName);
    }
}
