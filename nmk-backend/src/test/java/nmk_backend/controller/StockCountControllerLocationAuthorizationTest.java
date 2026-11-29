package nmk_backend.controller;

import nmk_backend.dto.StockCountSessionResponse;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import nmk_backend.service.StockCountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class StockCountControllerLocationAuthorizationTest {

    private StockCountService stockCountService;
    private AdminActionAuthorizationService authorizationService;
    private AdminLocationAccessService locationAccessService;
    private StockCountController controller;

    @BeforeEach
    void setUp() {
        stockCountService = mock(StockCountService.class);
        authorizationService = mock(AdminActionAuthorizationService.class);
        locationAccessService = mock(AdminLocationAccessService.class);
        controller = new StockCountController(
                stockCountService,
                authorizationService,
                locationAccessService
        );

        doThrow(new IllegalArgumentException("You are not assigned to this inventory location"))
                .when(locationAccessService).assertCanAccess("manager1", "MANAGER", 99L);
    }

    @Test
    void currentCountRejectsManagerOutsideAssignedLocation() {
        var response = controller.getCurrent(99L, managerAuthentication());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(stockCountService);
    }

    @Test
    void postingCountRejectsManagerBeforeConsumingApproval() {
        StockCountSessionResponse session = new StockCountSessionResponse(
                10L, 99L, "Other location", "READY_FOR_REVIEW", "Cycle count",
                "cashier1", "cashier1", null, null,
                null, null, null, null,
                1, 1, 1, List.of()
        );
        when(stockCountService.getSession(10L)).thenReturn(session);

        var response = controller.post(10L, "one-time-token", managerAuthentication());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(stockCountService).getSession(10L);
        verify(stockCountService, never()).post(anyLong(), anyString());
        verifyNoInteractions(authorizationService);
    }

    private UsernamePasswordAuthenticationToken managerAuthentication() {
        return new UsernamePasswordAuthenticationToken(
                "manager1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_MANAGER"))
        );
    }
}
