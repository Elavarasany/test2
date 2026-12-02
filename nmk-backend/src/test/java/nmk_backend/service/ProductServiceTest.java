package nmk_backend.service;

import nmk_backend.entity.Product;
import nmk_backend.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProductServiceTest {

    private ProductRepository productRepository;
    private ProductService service;

    @BeforeEach
    void setUp() {
        productRepository = mock(ProductRepository.class);
        service = new ProductService(productRepository);
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(productRepository.saveAndFlush(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private Product product(String name) {
        Product product = new Product();
        product.setName(name);
        product.setPrice(new BigDecimal("1500.00"));
        product.setCategory("FRAME");
        return product;
    }

    @Test
    void addProductDoesNotRequireLegacyStockAndStartsAtZero() {
        Product saved = service.addProduct(product("Frame"));

        assertEquals(0, saved.getStockQuantity());
        assertNull(saved.getId());
    }

    @Test
    void addProductRejectsNegativeLegacyStock() {
        Product input = product("Frame");
        input.setStockQuantity(-1);

        assertThrows(IllegalArgumentException.class, () -> service.addProduct(input));
        verify(productRepository, never()).save(any());
    }

    @Test
    void addProductRejectsBlankName() {
        Product input = product("   ");

        assertThrows(IllegalArgumentException.class, () -> service.addProduct(input));
    }

    @Test
    void updateProductPreservesExistingLegacyStockCounter() {
        Product existing = product("Frame");
        existing.setId(7L);
        existing.setVersion(3L);
        existing.setStockQuantity(12);
        when(productRepository.findById(7L)).thenReturn(Optional.of(existing));

        Product update = product("Frame renamed");
        update.setVersion(3L);
        update.setStockQuantity(0);

        Product result = service.updateProduct(7L, update);

        assertEquals("Frame renamed", result.getName());
        assertEquals(12, result.getStockQuantity());
    }

    @Test
    void activeProductListUsesQueryThatExcludesArchivedProducts() {
        when(productRepository.findByActiveTrueAndArchivedAtIsNull(any())).thenReturn(Page.empty());

        service.getActiveProducts(PageRequest.of(0, 10));

        verify(productRepository).findByActiveTrueAndArchivedAtIsNull(any());
    }

    @Test
    void archivedProductListUsesArchiveTimestampAsSourceOfTruth() {
        when(productRepository.findByArchivedAtIsNotNull(any())).thenReturn(Page.empty());

        service.getArchivedProducts(PageRequest.of(0, 10));

        verify(productRepository).findByArchivedAtIsNotNull(any());
    }

    @Test
    void restoreClearsArchiveMetadataWhenProductIsActiveButStillArchived() {
        Product archivedButActive = product("Puma");
        archivedButActive.setId(7L);
        archivedButActive.setActive(true);
        archivedButActive.setArchivedAt(java.time.LocalDateTime.now());
        archivedButActive.setArchiveReason("Product discontinued");
        archivedButActive.setArchivedStockQuantity(10);
        when(productRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(archivedButActive));

        service.restoreProduct(7L);

        assertTrue(archivedButActive.isActive());
        assertNull(archivedButActive.getArchivedAt());
        assertNull(archivedButActive.getArchiveReason());
        assertEquals(0, archivedButActive.getArchivedStockQuantity());
        verify(productRepository).saveAndFlush(archivedButActive);
    }

    @Test
    void getProductByIdReturnsNotFoundWhenProductDoesNotExist() {
        when(productRepository.findById(99L)).thenReturn(Optional.empty());

        org.springframework.web.server.ResponseStatusException exception = assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> service.getProductById(99L)
        );

        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, exception.getStatusCode());
    }

    @Test
    void updateProductRejectsStaleVersion() {
        Product existing = product("Frame");
        existing.setId(7L);
        existing.setVersion(3L);
        when(productRepository.findById(7L)).thenReturn(Optional.of(existing));

        Product update = product("Frame");
        update.setVersion(2L);

        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.updateProduct(7L, update));
    }
}
