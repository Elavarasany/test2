package nmk_backend.controller;

import nmk_backend.dto.InventoryAdjustmentRequest;
import nmk_backend.dto.InventoryReceiptRequest;
import nmk_backend.dto.InventoryReorderLevelRequest;
import nmk_backend.repository.AdminRepository;
import nmk_backend.service.AdminActionAuthorizationService;
import nmk_backend.service.AdminLocationAccessService;
import nmk_backend.service.InventoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class InventoryControllerLocationAuthorizationTest {

    private InventoryService inventoryService;
    private AdminRepository adminRepository;
    private AdminActionAuthorizationService authorizationService;
    private AdminLocationAccessService locationAccessService;
    private InventoryController controller;

    @BeforeEach
    void setUp() {
        inventoryService = mock(InventoryService.class);
        adminRepository = mock(AdminRepository.class);
        authorizationService = mock(AdminActionAuthorizationService.class);
        locationAccessService = mock(AdminLocationAccessService.class);
        controller = new InventoryController(
                inventoryService,
                adminRepository,
                authorizationService,
                locationAccessService
        );

        doThrow(new IllegalArgumentException("You are not assigned to this inventory location"))
                .when(locationAccessService).assertCanAccess("manager1", "MANAGER", 99L);
    }

    @Test
    void lowStockRejectsManagerOutsideAssignedLocation() {
        var response = controller.getLowStock(99L, managerAuthentication());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void movementHistoryRejectsManagerOutsideAssignedLocation() {
        var response = controller.getMovementHistory(99L, null, null, 0, 50, managerAuthentication());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void reorderLevelUpdateRejectsManagerOutsideAssignedLocation() {
        var response = controller.updateReorderLevel(
                new InventoryReorderLevelRequest(99L, 10L, 5),
                managerAuthentication()
        );

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(inventoryService);
    }

    @Test
    void stockAdjustmentRejectsManagerBeforeConsumingAuthorization() {
        InventoryAdjustmentRequest request = new InventoryAdjustmentRequest();
        request.setLocationId(99L);
        request.setVariantId(10L);
        request.setQuantityDelta(2);
        request.setIdempotencyKey("adjust-1");
        request.setReason("Count correction");

        var response = controller.adjustStock(request, "one-time-token", managerAuthentication());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(authorizationService, adminRepository, inventoryService);
    }

    @Test
    void stockReceiptRejectsManagerBeforeConsumingAuthorization() {
        InventoryReceiptRequest request = new InventoryReceiptRequest();
        request.setLocationId(99L);
        request.setVariantId(10L);
        request.setQuantity(2);
        request.setIdempotencyKey("receipt-1");
        request.setReason("Opening receipt");

        var response = controller.receiveStock(request, "one-time-token", managerAuthentication());

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verifyNoInteractions(authorizationService, adminRepository, inventoryService);
    }

    private UsernamePasswordAuthenticationToken managerAuthentication() {
        return new UsernamePasswordAuthenticationToken(
                "manager1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_MANAGER"))
        );
    }
}
