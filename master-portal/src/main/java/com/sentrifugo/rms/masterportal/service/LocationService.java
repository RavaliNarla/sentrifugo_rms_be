package com.sentrifugo.rms.masterportal.service;

import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.util.AddressFormat;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.StateEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.StateRepository;
import com.sentrifugo.rms.masterportal.dto.LocationDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class LocationService {

    private final LocationRepository locationRepository;
    private final StateRepository stateRepository;
    private final MasterSyncService masterSyncService;
    private final SecurityUtils securityUtils;

    public List<LocationDTO> getAll(String search, String hrmsToken) {
        safeSync(hrmsToken);
        Map<UUID, String> stateNames = stateRepository.findAll().stream()
                .collect(Collectors.toMap(StateEntity::getId, StateEntity::getName));
        List<LocationEntity> entities = (search == null || search.isBlank())
                ? locationRepository.findAllByOrderByNameAsc()
                : locationRepository.search(search.trim());
        return filterForPlant(entities).stream()
                .map(e -> toDto(e, e.getStateId() == null ? null : stateNames.get(e.getStateId())))
                .collect(Collectors.toList());
    }

    public Page<LocationDTO> search(String search, int page, int size, String hrmsToken) {
        safeSync(hrmsToken);
        Map<UUID, String> stateNames = stateRepository.findAll().stream()
                .collect(Collectors.toMap(StateEntity::getId, StateEntity::getName));
        // Load then filter so plant users only see their BU (Corporate sees all).
        List<LocationEntity> all = (search == null || search.isBlank())
                ? locationRepository.findAllByOrderByNameAsc()
                : locationRepository.search(search.trim());
        List<LocationDTO> filtered = filterForPlant(all).stream()
                .map(e -> toDto(e, e.getStateId() == null ? null : stateNames.get(e.getStateId())))
                .collect(Collectors.toList());
        Pageable pageable = PageRequest.of(page, size);
        int from = Math.min((int) pageable.getOffset(), filtered.size());
        int to = Math.min(from + pageable.getPageSize(), filtered.size());
        return new PageImpl<>(filtered.subList(from, to), pageable, filtered.size());
    }

    private List<LocationEntity> filterForPlant(List<LocationEntity> entities) {
        UserEntity user = securityUtils.getCurrentUser();
        LocationScope scope = LocationScope.of(user);
        if (scope.corporate()) {
            return entities;
        }
        if (scope.locationId() == null) {
            return List.of();
        }
        return entities.stream()
                .filter(e -> scope.locationId().equals(e.getId()))
                .collect(Collectors.toList());
    }

    public LocationDTO add(LocationDTO dto) {
        throw new CommonException("Locations are synced from HRMS business units. Add them in HRMS, then refresh this list.");
    }

    public LocationDTO update(UUID id, LocationDTO dto) {
        throw new CommonException("Locations are synced from HRMS business units and cannot be edited in RMS.");
    }

    public void delete(UUID id) {
        throw new CommonException("Locations cannot be deleted in RMS. Deactivate the business unit in HRMS.");
    }

    private void safeSync(String hrmsToken) {
        try {
            masterSyncService.syncLocations(hrmsToken);
        } catch (Exception ex) {
            log.warn("Location sync failed; returning existing RMS copy: {}", ex.getMessage());
        }
    }

    private LocationDTO toDto(LocationEntity entity, String stateName) {
        return LocationDTO.builder()
                .id(entity.getId())
                .hrmsId(entity.getHrmsId())
                .name(entity.getName())
                .code(entity.getCode())
                .stateId(entity.getStateId())
                .stateName(stateName)
                .address(AddressFormat.normalize(entity.getAddress()))
                .build();
    }
}
