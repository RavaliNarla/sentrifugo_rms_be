package com.sentrifugo.rms.common.util;

import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.entity.UserEntity;

import java.util.Locale;
import java.util.UUID;

/**
 * Plant vs Corporate data scope (UAT_24 / UAT_25).
 * Corporate users (e.g. CORPORATE OFFICE / CRP) see all locations; others are locked to their BU.
 */
public record LocationScope(boolean corporate, UUID locationId, String locationHrmsId, String locationName) {

    public static LocationScope of(UserEntity user) {
        if (user == null) {
            return restricted(null, null, null);
        }
        return of(user.getLocationId(), user.getLocationHrmsId(), user.getLocationName());
    }

    public static LocationScope of(UUID locationId, String locationHrmsId, String locationName) {
        if (isCorporateLocation(locationName, null)) {
            return new LocationScope(true, locationId, locationHrmsId, locationName);
        }
        return restricted(locationId, locationHrmsId, locationName);
    }

    public static LocationScope of(LocationEntity loc) {
        if (loc == null) {
            return restricted(null, null, null);
        }
        if (isCorporateLocation(loc.getName(), loc.getCode())) {
            return new LocationScope(true, loc.getId(), loc.getHrmsId(), loc.getName());
        }
        return restricted(loc.getId(), loc.getHrmsId(), loc.getName());
    }

    public static boolean isCorporateLocation(String name, String code) {
        if (code != null && !code.isBlank() && "CRP".equalsIgnoreCase(code.trim())) {
            return true;
        }
        if (name == null || name.isBlank()) {
            return false;
        }
        return name.toUpperCase(Locale.ROOT).contains("CORPORATE");
    }

    /** Plant user with unknown BU — treat as restricted with no id (sees nothing until synced). */
    private static LocationScope restricted(UUID locationId, String locationHrmsId, String locationName) {
        return new LocationScope(false, locationId, locationHrmsId, locationName);
    }

    public boolean canAccessLocation(UUID otherLocationId) {
        if (corporate) {
            return true;
        }
        if (locationId == null || otherLocationId == null) {
            return false;
        }
        return locationId.equals(otherLocationId);
    }
}
