package nmk_backend.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CustomerIdentityServiceTest {

    private JdbcTemplate jdbcTemplate;
    private CustomerIdentityService service;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        service = new CustomerIdentityService(jdbcTemplate);
    }

    @Test
    void normalizesTenDigitAndPlus91MobileNumbersToSameCustomerKey() {
        assertEquals("9876543210", service.normalizeCustomerKey("9876543210"));
        assertEquals("9876543210", service.normalizeCustomerKey("+91 98765-43210"));
    }

    @Test
    void rejectsMalformedOrNonIndianMobileNumbers() {
        assertThrows(IllegalArgumentException.class, () -> service.normalizeCustomerKey("abc9876543210"));
        assertThrows(IllegalArgumentException.class, () -> service.normalizeCustomerKey("123456789"));
        assertThrows(IllegalArgumentException.class, () -> service.normalizeCustomerKey("+1 9876543210"));
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsExistingPersistentIdWithoutAllocatingAnother() {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of("NMK-0042"));

        String customerId = service.getOrCreateCustomerId("+91 98765 43210");

        assertEquals("NMK-0042", customerId);
        verify(jdbcTemplate, never()).queryForObject(anyString(), eq(Integer.class));
        verify(jdbcTemplate, never()).update(contains("INSERT INTO customer_identity_registry"), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allocatesSequentialFourDigitIdAndPersistsCreationTimestamp() {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(), List.of());
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class))).thenReturn(42);

        String customerId = service.getOrCreateCustomerId("9876543210");

        assertEquals("NMK-0042", customerId);
        verify(jdbcTemplate).update(contains("INSERT INTO customer_identity_registry"), any(Object[].class));
        verify(jdbcTemplate).update(contains("UPDATE customer_identity_sequence"), eq(43));
    }

    @Test
    @SuppressWarnings("unchecked")
    void refusesToAllocateBeyondFourDigitCapacity() {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(), List.of());
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class))).thenReturn(10000);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> service.getOrCreateCustomerId("9876543210")
        );

        assertTrue(failure.getMessage().contains("capacity"));
        verify(jdbcTemplate, never()).update(contains("INSERT INTO customer_identity_registry"), any(Object[].class));
    }
}
