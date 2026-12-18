package nmk_backend.service;

import nmk_backend.entity.Admin;
import nmk_backend.repository.AdminRepository;
import nmk_backend.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class AdminAuthServiceTest {

    @Test
    void loginRejectsPasswordOverBcryptUtf8ByteLimitBeforeLookup() {
        AdminRepository repository = mock(AdminRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtService jwtService = mock(JwtService.class);
        AdminAuthService service = new AdminAuthService(repository, encoder, jwtService);

        assertThrows(IllegalArgumentException.class,
                () -> service.login("admin", "😀".repeat(19)));

        verifyNoInteractions(repository, encoder, jwtService);
    }

    @Test
    void passwordVerificationRejectsPasswordOverBcryptUtf8ByteLimit() {
        AdminRepository repository = mock(AdminRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtService jwtService = mock(JwtService.class);
        AdminAuthService service = new AdminAuthService(repository, encoder, jwtService);

        assertThrows(IllegalArgumentException.class,
                () -> service.verifyPassword("admin", "😀".repeat(19)));

        verifyNoInteractions(repository, encoder, jwtService);
    }

    @Test
    void loginContinuesForPasswordWithinBcryptUtf8ByteLimit() {
        AdminRepository repository = mock(AdminRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtService jwtService = mock(JwtService.class);
        AdminAuthService service = new AdminAuthService(repository, encoder, jwtService);
        Admin admin = new Admin();
        admin.setUsername("admin");
        admin.setPassword("encoded");
        when(repository.findByUsernameIgnoreCase("admin")).thenReturn(Optional.of(admin));
        when(encoder.matches("valid-password", "encoded")).thenReturn(true);
        when(jwtService.generateToken("admin")).thenReturn("jwt");

        service.login("admin", "valid-password");

        verify(encoder).matches("valid-password", "encoded");
        verify(jwtService).generateToken("admin");
    }

    @Test
    void changePasswordStoresEncodedPasswordAfterVerifyingCurrentPassword() {
        AdminRepository repository = mock(AdminRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtService jwtService = mock(JwtService.class);
        AdminAuthService service = new AdminAuthService(repository, encoder, jwtService);
        Admin admin = new Admin();
        admin.setUsername("cashier");
        admin.setPassword("old-hash");
        when(repository.findByUsernameIgnoreCase("cashier")).thenReturn(Optional.of(admin));
        when(encoder.matches("old-password", "old-hash")).thenReturn(true);
        when(encoder.matches("new-pass-8", "old-hash")).thenReturn(false);
        when(encoder.encode("new-pass-8")).thenReturn("new-hash");

        service.changePassword("cashier", "old-password", "new-pass-8");

        org.junit.jupiter.api.Assertions.assertEquals("new-hash", admin.getPassword());
        verify(repository).save(admin);
    }

    @Test
    void changePasswordRejectsPasswordsShorterThanEightCharacters() {
        AdminRepository repository = mock(AdminRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtService jwtService = mock(JwtService.class);
        AdminAuthService service = new AdminAuthService(repository, encoder, jwtService);

        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("admin", "old-password", "short7"));

        verifyNoInteractions(repository, encoder, jwtService);
    }

    @Test
    void changePasswordRejectsIncorrectCurrentPassword() {
        AdminRepository repository = mock(AdminRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtService jwtService = mock(JwtService.class);
        AdminAuthService service = new AdminAuthService(repository, encoder, jwtService);
        Admin admin = new Admin();
        admin.setUsername("admin");
        admin.setPassword("stored-hash");
        when(repository.findByUsernameIgnoreCase("admin")).thenReturn(Optional.of(admin));
        when(encoder.matches("wrong-password", "stored-hash")).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("admin", "wrong-password", "new-pass-8"));

        verify(repository, never()).save(any());
    }

}
