
package nmk_backend.service;

import nmk_backend.entity.Product;
import nmk_backend.dto.AdminProductResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import nmk_backend.repository.ProductRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Objects;

@Service
public class ProductService {

    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public List<Product> getActiveProducts() {
        return productRepository.findAll()
                .stream()
                .filter(Product::isActive)
                .filter(product -> product.getArchivedAt() == null)
                .toList();
    }

    public List<Product> getAllProducts() {
        return productRepository.findAll();
    }

    @Transactional(readOnly = true)
    public Page<AdminProductResponse> getAllProducts(Pageable pageable) {
        return productRepository.findAll(pageable).map(AdminProductResponse::from);
    }

    @Transactional(readOnly = true)
    public Page<AdminProductResponse> getActiveProducts(Pageable pageable) {
        return productRepository.findByActiveTrueAndArchivedAtIsNull(pageable).map(AdminProductResponse::from);
    }

    @Transactional(readOnly = true)
    public Page<AdminProductResponse> getArchivedProducts(Pageable pageable) {
        return productRepository.findByArchivedAtIsNotNull(pageable).map(AdminProductResponse::from);
    }

    @Transactional
    public void restoreProduct(Long id) {
        if (id == null || id <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid product ID is required");
        }

        Product product = productRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Product not found"
                ));

        if (!product.isActive() || product.getArchivedAt() != null) {
            product.setActive(true);
            // Clear the archive marker only. Archiving preserved the inventory balances.
            product.setArchivedAt(null);
            product.setArchiveReason(null);
            product.setArchivedStockQuantity(0);
            productRepository.saveAndFlush(product);
        }
    }

    public Product getProductById(Long id) {
        return productRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Product not found"
                ));
    }

    @Transactional
    public Product addProduct(Product product) {

        validateProduct(product);
        normalizeCategoryFields(product);

        product.setId(null);
        product.setVersion(null);
        // Sellable stock is tracked per variant and location (InventoryBalance).
        // The legacy column is a NOT NULL counter kept only for historical
        // LEGACY_PRODUCT reservations, so a new product starts at zero.
        if (product.getStockQuantity() == null) {
            product.setStockQuantity(0);
        }
        if (product.getWebsiteVisible() == null) {
            product.setWebsiteVisible(true);
        }

        return productRepository.save(product);
    }

    @Transactional
    public Product updateProduct(Long id, Product updatedProduct) {

        Product existingProduct = getProductById(id);
        if (existingProduct.getArchivedAt() != null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Archived products are read-only. Restore the product before editing it."
            );
        }

        if (updatedProduct.getVersion() == null ||
                !Objects.equals(updatedProduct.getVersion(), existingProduct.getVersion())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This product was changed by another operation. Reload the product and try again."
            );
        }

        validateProduct(updatedProduct);
        normalizeCategoryFields(updatedProduct);

        existingProduct.setName(updatedProduct.getName());
        existingProduct.setGender(updatedProduct.getGender());
        existingProduct.setCategory(updatedProduct.getCategory());
        existingProduct.setDescription(updatedProduct.getDescription());
        existingProduct.setPrice(updatedProduct.getPrice());
        // Do not overwrite the legacy stock counter from the product form: it
        // is not the source of truth and changing it would corrupt in-flight
        // LEGACY_PRODUCT reservations. Inventory is managed separately.
        existingProduct.setImageUrl(updatedProduct.getImageUrl());
        existingProduct.setSpecifications(updatedProduct.getSpecifications());
        existingProduct.setActive(updatedProduct.isActive());
        // POS clients that do not send this optional field must not overwrite website visibility.
        if (updatedProduct.getWebsiteVisible() != null) {
            existingProduct.setWebsiteVisible(updatedProduct.getWebsiteVisible());
        }

        return productRepository.saveAndFlush(existingProduct);
    }

    private void normalizeCategoryFields(Product product) {
        String category = product.getCategory() == null ? "" : product.getCategory().trim().toLowerCase(java.util.Locale.ROOT);
        if (category.equals("optical lenses") || category.equals("contact lenses")) {
            // Gender is not a meaningful attribute for lens inventory. Persist SQL NULL, not an empty string.
            product.setGender(null);
            if (product.getSpecifications() != null) {
                java.util.Map<String, Object> specifications = new java.util.HashMap<>(product.getSpecifications());
                specifications.remove("gender");
                specifications.remove("size");
                specifications.remove("color");
                specifications.remove("frameColor");
                specifications.remove("variantColor");
                specifications.remove("variantSize");
                product.setSpecifications(specifications);
            }
        }
    }

    private void validateProduct(Product product) {

        if (product.getName() == null || product.getName().isBlank()) {
            throw new IllegalArgumentException("Product name is required");
        }

        if (product.getPrice() == null || product.getPrice().signum() < 0) {
            throw new IllegalArgumentException("Valid product price is required");
        }

        // Stock quantity is optional on product entry (inventory is managed per
        // variant and location), but a supplied legacy value must not be negative.
        if (product.getStockQuantity() != null && product.getStockQuantity() < 0) {
            throw new IllegalArgumentException("Legacy stock quantity cannot be negative");
        }
    }

    @Transactional
    public void deleteProduct(Long id) {
        if (id == null || id <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid product ID is required");
        }

        Product product = productRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Product not found"
                ));

        // Products are referenced by variants, inventory balances, stock movements,
        // and historical sales. Preserve those records and deactivate the catalogue item.
        if (product.isActive()) {
            product.setActive(false);
            productRepository.saveAndFlush(product);
        }
    }
}
