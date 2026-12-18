package nmk_backend.controller;

import nmk_backend.service.AdminAuthService;
import nmk_backend.service.AdminActionAuthorizationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController {

    private final AdminAuthService adminAuthService;
    private final AdminActionAuthorizationService authorizationService;

    public AdminAuthController(
            AdminAuthService adminAuthService,
            AdminActionAuthorizationService authorizationService
    ) {
        this.adminAuthService = adminAuthService;
        this.authorizationService = authorizationService;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        String password = request.get("password");

        if (username == null || password == null || username.isBlank() || password.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Username and password are required"));
        }

        try {
            String token = adminAuthService.login(username, password);
            return ResponseEntity.ok(Map.of(
                    "message", "Login successful",
                    "token", token,
                    "username", username.trim(),
                    "role", adminAuthService.getRole(username)
            ));
        } catch (RuntimeException exception) {
            return ResponseEntity.status(401).body(Map.of("message", "Invalid username or password"));
        }
    }

    @PostMapping("/verify-password")
    public ResponseEntity<?> verifyPassword(
            @RequestBody Map<String, String> request,
            Authentication authentication
    ) {
        String password = request.get("password");
        if (password == null || password.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Password is required"));
        }
        try {
            adminAuthService.verifyPassword(authentication.getName(), password);
            return ResponseEntity.ok(Map.of("verified", true));
        } catch (RuntimeException exception) {
            return ResponseEntity.status(400).body(Map.of("message", "Incorrect admin password"));
        }
    }

    @PostMapping("/change-password")
    public ResponseEntity<?> changePassword(
            @RequestBody Map<String, String> request,
            Authentication authentication
    ) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(401).body(Map.of("message", "Please sign in again"));
        }
        try {
            adminAuthService.changePassword(
                    authentication.getName(),
                    request.get("currentPassword"),
                    request.get("newPassword")
            );
            return ResponseEntity.ok(Map.of("message", "Password changed successfully"));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }

    @PostMapping("/authorize-action")
    public ResponseEntity<?> authorizeAction(
            @RequestBody Map<String, String> request,
            Authentication authentication
    ) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(401).body(Map.of("message", "Admin login required"));
        }

        String password = request.get("password");
        String action = request.get("action");
        if (password == null || password.isBlank() || action == null || action.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Password and action are required"));
        }

        try {
            String authorizationToken = authorizationService.authorizeAction(
                    authentication.getName(), password, action
            );
            return ResponseEntity.ok(Map.of(
                    "authorizationToken", authorizationToken,
                    "expiresInSeconds", 120
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(Map.of("message", exception.getMessage()));
        }
    }
}