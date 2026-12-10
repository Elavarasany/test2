package nmk_backend.service;

import nmk_backend.dto.AdminLocationCreateRequest;
import nmk_backend.dto.AdminLocationResponse;
import nmk_backend.entity.InventoryLocation;
import nmk_backend.repository.InventoryLocationRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

@Service
public class AdminLocationManagementService {
    private final InventoryLocationRepository locationRepository;

    public AdminLocationManagementService(InventoryLocationRepository locationRepository) {
        this.locationRepository = locationRepository;
    }

    @Transactional(readOnly = true)
    public List<AdminLocationResponse> getLocations() {
        return locationRepository.findAll().stream()
                .sorted(Comparator.comparing(InventoryLocation::getCode, String.CASE_INSENSITIVE_ORDER))
                .map(AdminLocationResponse::from)
                .toList();
    }

    @Transactional
    public AdminLocationResponse createLocation(AdminLocationCreateRequest request) {
        String code = request.code().trim().toUpperCase(Locale.ROOT);
        String name = request.name().trim();
        String address = request.address() == null || request.address().isBlank()
                ? null : request.address().trim();

        if (locationRepository.existsByCode(code)) {
            throw new IllegalArgumentException("A location with this code already exists.");
        }

        InventoryLocation location = new InventoryLocation();
        location.setCode(code);
        location.setName(name);
        location.setAddressSnapshot(address);
        location.setActive(true);
        try {
            return AdminLocationResponse.from(locationRepository.saveAndFlush(location));
        } catch (DataIntegrityViolationException exception) {
            throw new IllegalArgumentException("A location with this code already exists.");
        }
    }
}
