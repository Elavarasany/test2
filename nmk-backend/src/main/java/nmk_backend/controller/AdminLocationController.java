package nmk_backend.controller;

import jakarta.validation.Valid;
import nmk_backend.dto.AdminLocationCreateRequest;
import nmk_backend.service.AdminLocationManagementService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/locations")
public class AdminLocationController {
    private final AdminLocationManagementService service;

    public AdminLocationController(AdminLocationManagementService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<?> getLocations() {
        return ResponseEntity.ok(service.getLocations());
    }

    @PostMapping
    public ResponseEntity<?> createLocation(@Valid @RequestBody AdminLocationCreateRequest request) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(service.createLocation(request));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        } catch (DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "A location with this code already exists."));
        }
    }
}
