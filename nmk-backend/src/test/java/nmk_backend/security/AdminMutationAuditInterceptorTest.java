package nmk_backend.security;

import nmk_backend.entity.AdminAuditEvent;
import nmk_backend.service.AdminAuditEventService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminMutationAuditInterceptorTest {
    @Mock
    private AdminAuditEventService auditService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsAdminMutationWithoutCapturingRequestBody() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("cashier", "n/a",
                        List.of(new SimpleGrantedAuthority("ROLE_CASHIER")))
        );
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/admin/pos/checkout");
        request.setMethod("POST");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("User-Agent", "NMK-POS-Test");
        request.addHeader("X-Request-ID", "req-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(201);

        new AdminMutationAuditInterceptor(auditService)
                .afterCompletion(request, response, new Object(), null);

        ArgumentCaptor<AdminAuditEvent> captor = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditService).record(captor.capture());
        AdminAuditEvent event = captor.getValue();
        assertEquals("cashier", event.getActorUsername());
        assertEquals("ROLE_CASHIER", event.getActorAuthorities());
        assertEquals("POST", event.getHttpMethod());
        assertEquals("/api/admin/pos/checkout", event.getRequestPath());
        assertEquals(201, event.getResponseStatus());
        assertEquals("SUCCESS", event.getOutcome());
        assertEquals("req-123", event.getRequestId());
        assertEquals("NMK-POS-Test", event.getUserAgent());
    }

    @Test
    void recordsFailedMutationsButIgnoresReadsAndNonAdminPaths() throws Exception {
        MockHttpServletRequest failed = new MockHttpServletRequest();
        failed.setRequestURI("/api/admin/pos/shifts/open");
        failed.setMethod("POST");
        MockHttpServletResponse failedResponse = new MockHttpServletResponse();
        failedResponse.setStatus(400);

        AdminMutationAuditInterceptor interceptor = new AdminMutationAuditInterceptor(auditService);
        interceptor.afterCompletion(failed, failedResponse, new Object(), null);

        MockHttpServletRequest read = new MockHttpServletRequest();
        read.setRequestURI("/api/admin/pos/catalog");
        read.setMethod("GET");
        interceptor.afterCompletion(read, new MockHttpServletResponse(), new Object(), null);

        MockHttpServletRequest publicMutation = new MockHttpServletRequest();
        publicMutation.setRequestURI("/api/orders/checkout");
        publicMutation.setMethod("POST");
        interceptor.afterCompletion(publicMutation, new MockHttpServletResponse(), new Object(), null);

        ArgumentCaptor<AdminAuditEvent> captor = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditService, times(1)).record(captor.capture());
        assertEquals("FAILURE", captor.getValue().getOutcome());
        assertEquals(400, captor.getValue().getResponseStatus());
    }

    @Test
    void auditsPrescriptionReadsButDoesNotAuditOtherReadsOrSimilarPaths() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("manager", "n/a",
                        List.of(new SimpleGrantedAuthority("ROLE_MANAGER")))
        );
        AdminMutationAuditInterceptor interceptor = new AdminMutationAuditInterceptor(auditService);

        MockHttpServletRequest prescription = new MockHttpServletRequest();
        prescription.setRequestURI("/api/admin/orders/42/items/7/prescription");
        prescription.setMethod("GET");
        MockHttpServletResponse deniedResponse = new MockHttpServletResponse();
        deniedResponse.setStatus(403);
        interceptor.afterCompletion(prescription, deniedResponse, new Object(), null);

        MockHttpServletRequest posPrescription = new MockHttpServletRequest();
        posPrescription.setRequestURI("/api/admin/pos/sales/81/items/12/prescription");
        posPrescription.setMethod("GET");
        MockHttpServletResponse posResponse = new MockHttpServletResponse();
        posResponse.setStatus(200);
        interceptor.afterCompletion(posPrescription, posResponse, new Object(), null);

        MockHttpServletRequest ordinaryRead = new MockHttpServletRequest();
        ordinaryRead.setRequestURI("/api/admin/orders");
        ordinaryRead.setMethod("GET");
        interceptor.afterCompletion(ordinaryRead, new MockHttpServletResponse(), new Object(), null);

        MockHttpServletRequest malformedPath = new MockHttpServletRequest();
        malformedPath.setRequestURI("/api/admin/orders/42/items/7/prescription/extra");
        malformedPath.setMethod("GET");
        interceptor.afterCompletion(malformedPath, new MockHttpServletResponse(), new Object(), null);

        ArgumentCaptor<AdminAuditEvent> captor = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditService, times(2)).record(captor.capture());
        List<AdminAuditEvent> events = captor.getAllValues();
        AdminAuditEvent event = events.get(0);
        assertEquals("GET", event.getHttpMethod());
        assertEquals("/api/admin/orders/42/items/7/prescription", event.getRequestPath());
        assertEquals(403, event.getResponseStatus());
        assertEquals("FAILURE", event.getOutcome());
        assertEquals("manager", event.getActorUsername());
        assertEquals("/api/admin/pos/sales/81/items/12/prescription", events.get(1).getRequestPath());
        assertEquals("SUCCESS", events.get(1).getOutcome());
    }

    @Test
    void auditsSensitiveShiftAndSalesReadsWithOnlyWhitelistedBusinessContext() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("manager", "n/a",
                        List.of(new SimpleGrantedAuthority("ROLE_MANAGER")))
        );
        AdminMutationAuditInterceptor interceptor = new AdminMutationAuditInterceptor(auditService);
        MockHttpServletRequest shiftHistory = new MockHttpServletRequest();
        shiftHistory.setRequestURI("/api/admin/pos/shifts/history");
        shiftHistory.setMethod("GET");
        shiftHistory.addParameter("locationId", "12");
        shiftHistory.addParameter("registerId", "4");
        shiftHistory.addParameter("token", "must-not-be-recorded");
        interceptor.afterCompletion(shiftHistory, new MockHttpServletResponse(), new Object(), null);
        MockHttpServletRequest saleDetail = new MockHttpServletRequest();
        saleDetail.setRequestURI("/api/admin/pos/sales/81");
        saleDetail.setMethod("GET");
        saleDetail.addParameter("locationId", "12");
        interceptor.afterCompletion(saleDetail, new MockHttpServletResponse(), new Object(), null);
        ArgumentCaptor<AdminAuditEvent> captor = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditService, times(2)).record(captor.capture());
        List<AdminAuditEvent> events = captor.getAllValues();
        assertTrue(events.get(0).getRequestPath().contains("locationId=12"));
        assertTrue(events.get(0).getRequestPath().contains("registerId=4"));
        assertFalse(events.get(0).getRequestPath().contains("must-not-be-recorded"));
        assertTrue(events.get(1).getRequestPath().contains("/sales/81"));
        assertTrue(events.get(1).getRequestPath().contains("locationId=12"));
    }

    @Test
    void doesNotAuditOrdinaryPosReadsOrUnrelatedShiftLikePaths() throws Exception {
        AdminMutationAuditInterceptor interceptor = new AdminMutationAuditInterceptor(auditService);
        MockHttpServletRequest catalog = new MockHttpServletRequest();
        catalog.setRequestURI("/api/admin/pos/catalog");
        catalog.setMethod("GET");
        interceptor.afterCompletion(catalog, new MockHttpServletResponse(), new Object(), null);
        MockHttpServletRequest unrelated = new MockHttpServletRequest();
        unrelated.setRequestURI("/api/admin/pos/shifts/123/unrelated");
        unrelated.setMethod("GET");
        interceptor.afterCompletion(unrelated, new MockHttpServletResponse(), new Object(), null);
        verifyNoInteractions(auditService);
    }

    @Test
    void rejectsUntrustedRequestId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/admin/pos/shifts/open");
        request.setMethod("POST");
        request.addHeader("X-Request-ID", "bad request id");
        new AdminMutationAuditInterceptor(auditService)
                .afterCompletion(request, new MockHttpServletResponse(), new Object(), null);

        ArgumentCaptor<AdminAuditEvent> captor = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditService).record(captor.capture());
        assertNull(captor.getValue().getRequestId());
    }
}