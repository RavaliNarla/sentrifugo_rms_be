package com.sentrifugo.rms.common.service;

import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Resolves and persists a user's work location (HRMS BU → {@code common.locations}).
 */
@Service
@RequiredArgsConstructor
public class UserLocationService {

    private final LocationRepository locationRepository;
    private final UserRepository userRepository;

    public LocationScope scopeOf(UserEntity user) {
        return LocationScope.of(user);
    }

    @Transactional
    public UserEntity applyHrmsBusinessUnit(UserEntity user, String businessUnitHrmsId, String businessUnitName) {
        if (user == null) {
            return null;
        }
        if (businessUnitHrmsId == null || businessUnitHrmsId.isBlank()) {
            return user;
        }
        LocationEntity loc = locationRepository.findIncludingInactiveByHrmsId(businessUnitHrmsId.trim())
                .orElse(null);
        if (loc == null) {
            // Location may not be synced yet — keep name hint only
            user.setLocationId(null);
            user.setLocationHrmsId(businessUnitHrmsId.trim());
            user.setLocationName(businessUnitName);
            return userRepository.save(user);
        }
        user.setLocationId(loc.getId());
        user.setLocationHrmsId(loc.getHrmsId());
        user.setLocationName(loc.getName());
        return userRepository.save(user);
    }

    /** Plant users may only use their own location UUID; Corporate may use any. */
    public UUID requireWritableLocationId(UserEntity user, UUID requestedLocationId) {
        LocationScope scope = LocationScope.of(user);
        if (scope.corporate()) {
            return requestedLocationId;
        }
        if (scope.locationId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Your work location is not set. Re-enter Recruitment from HRMS after master locations are synced.");
        }
        if (requestedLocationId == null || scope.locationId().equals(requestedLocationId)) {
            return scope.locationId();
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "You can only create or edit data for your work location (" + scope.locationName() + ").");
    }

    public void assertCanAccessLocation(UserEntity user, UUID locationId) {
        if (!LocationScope.of(user).canAccessLocation(locationId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "That location is outside your plant scope.");
        }
    }
}
