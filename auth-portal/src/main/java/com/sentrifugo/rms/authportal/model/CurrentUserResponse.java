package com.sentrifugo.rms.authportal.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CurrentUserResponse {
    private UUID id;
    private String name;
    private String email;
    private String role;
    private String employeeId;
    private UUID locationId;
    private String locationHrmsId;
    private String locationName;
    private boolean corporateAccess;
    private Map<String, Boolean> privileges;
    /** Profile-menu breakdown: section → privilege lines. */
    private Map<String, List<String>> accessDetails;
}
