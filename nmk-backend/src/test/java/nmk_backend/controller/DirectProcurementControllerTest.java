package nmk_backend.controller;

import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import nmk_backend.service.DirectGoodsReceiptService;
import nmk_backend.service.DirectSupplierReturnService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class DirectProcurementControllerTest {
    private Authentication authentication;
    private AdminLocationAccessService locations;

    @BeforeEach
    void setUp() {
        authentication = mock(Authentication.class);
        locations = mock(AdminLocationAccessService.class);
        when(authentication.getName()).thenReturn("manager.one");
        when(authentication.getAuthorities()).thenReturn(
                List.of(new SimpleGrantedAuthority("ROLE_MANAGER")));
    }

    @Test
    void goodsReceiptConfirmationReturnsBadRequestForInvalidBusinessTransition() {
        DirectGoodsReceiptService service = mock(DirectGoodsReceiptService.class);
        AdminActionAuthorizationService authorization = mock(AdminActionAuthorizationService.class);
        when(service.detail(9L)).thenReturn(Map.of("locationId", 2L));
        when(service.confirm(9L, "manager.one"))
                .thenThrow(new IllegalArgumentException("The receipt supplier is inactive"));
        DirectGoodsReceiptController controller =
                new DirectGoodsReceiptController(service, authorization, locations);

        var response = controller.confirm(9L, "valid-action-token", authentication);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verify(authorization).consumeAuthorization("manager.one", "valid-action-token", "GOODS_RECEIPT");
    }

    @Test
    void goodsReceiptConfirmationReturnsForbiddenForLocationAccessFailure() {
        DirectGoodsReceiptService service = mock(DirectGoodsReceiptService.class);
        AdminActionAuthorizationService authorization = mock(AdminActionAuthorizationService.class);
        when(service.detail(9L)).thenReturn(Map.of("locationId", 2L));
        doThrow(new IllegalArgumentException("Location is not assigned"))
                .when(locations).assertCanAccess("manager.one", "MANAGER", 2L);
        DirectGoodsReceiptController controller =
                new DirectGoodsReceiptController(service, authorization, locations);

        var response = controller.confirm(9L, "valid-action-token", authentication);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(authorization);
        verify(service, never()).confirm(anyLong(), anyString());
    }

    @Test
    void directSupplierReturnValidationFailureReturnsBadRequest() {
        DirectSupplierReturnService returns = mock(DirectSupplierReturnService.class);
        AdminActionAuthorizationService authorization = mock(AdminActionAuthorizationService.class);
        when(returns.getReceiptLocation(12L)).thenReturn(2L);
        doThrow(new IllegalArgumentException("Return quantity exceeds the remaining accepted quantity"))
                .when(returns).create(anyMap(), eq("manager.one"));
        DirectSupplierReturnController controller =
                new DirectSupplierReturnController(returns, authorization, locations);

        var response = controller.create(Map.of(
                "directGoodsReceiptId", 12L,
                "reason", "Damaged frame",
                "idempotencyKey", "return-key",
                "items", List.of(Map.of("variantId", 5L, "quantity", 1))
        ), "valid-action-token", authentication);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    @Test
    void directSupplierReturnLocationFailureReturnsForbiddenBeforeAuthorization() {
        DirectSupplierReturnService returns = mock(DirectSupplierReturnService.class);
        AdminActionAuthorizationService authorization = mock(AdminActionAuthorizationService.class);
        when(returns.getReceiptLocation(12L)).thenReturn(2L);
        doThrow(new IllegalArgumentException("Location is not assigned"))
                .when(locations).assertCanAccess("manager.one", "MANAGER", 2L);
        DirectSupplierReturnController controller =
                new DirectSupplierReturnController(returns, authorization, locations);

        var response = controller.create(Map.of("directGoodsReceiptId", 12L),
                "valid-action-token", authentication);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(authorization);
        verify(returns, never()).create(anyMap(), anyString());
    }
}
