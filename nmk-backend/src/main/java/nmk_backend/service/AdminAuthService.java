package nmk_backend.service;

import nmk_backend.entity.Admin;
import nmk_backend.repository.AdminRepository;
import nmk_backend.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.nio.charset.StandardCharsets;

@Service
public class AdminAuthService {

    private final AdminRepository adminRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AdminAuthService(
            AdminRepository adminRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.adminRepository = adminRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public String login(String username, String password) {
        validatePasswordLength(password);
        Admin admin = adminRepository.findByUsernameIgnoreCase(username.trim())
                .orElseThrow(() -> new RuntimeException("Invalid username or password"));

        if (!admin.isEnabled() || !passwordEncoder.matches(password, admin.getPassword())) {
            throw new RuntimeException("Invalid username or password");
        }

        return jwtService.generateToken(admin.getUsername());
    }

    public String getRole(String username) {
        return adminRepository.findByUsernameIgnoreCase(username.trim())
                .filter(Admin::isEnabled)
                .map(Admin::getRole)
                .orElseThrow(() -> new RuntimeException("Staff account is disabled or missing"));
    }

    public void verifyPassword(String username, String password) {
        validatePasswordLength(password);
        Admin admin = adminRepository.findByUsernameIgnoreCase(username.trim())
                .filter(Admin::isEnabled)
                .orElseThrow(() -> new RuntimeException("Invalid admin"));

        if (!passwordEncoder.matches(password, admin.getPassword())) {
            throw new RuntimeException("Incorrect password");
        }
    }
    @Transactional
    public void changePassword(String username, String currentPassword, String newPassword) {
        if (currentPassword == null || currentPassword.isBlank()) {
            throw new IllegalArgumentException("Current password is required");
        }
        validateNewPassword(newPassword);
        Admin admin = adminRepository.findByUsernameIgnoreCase(username.trim())
                .filter(Admin::isEnabled)
                .orElseThrow(() -> new IllegalArgumentException("Your account is unavailable"));

        if (!passwordEncoder.matches(currentPassword, admin.getPassword())) {
            throw new IllegalArgumentException("Current password is incorrect");
        }
        if (passwordEncoder.matches(newPassword, admin.getPassword())) {
            throw new IllegalArgumentException("New password must be different from your current password");
        }

        admin.setPassword(passwordEncoder.encode(newPassword));
        adminRepository.save(admin);
    }

    private void validateNewPassword(String password) {
        if (password == null || password.codePointCount(0, password.length()) < 8) {
            throw new IllegalArgumentException("New password must contain at least 8 characters");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("New password must not exceed 72 UTF-8 bytes");
        }
    }

    private void validatePasswordLength(String password) {
        if (password == null
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Invalid username or password");
        }
    }
}
