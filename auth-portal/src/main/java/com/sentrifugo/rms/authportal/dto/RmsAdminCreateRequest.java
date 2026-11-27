package com.sentrifugo.rms.authportal.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class RmsAdminCreateRequest {

    @NotBlank(message = "Name is required")
    private String name;

    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    private String email;

    @NotBlank(message = "Employee Id from HRMS is required")
    private String employeeId;

    /** HRMS business-unit id — used to stamp work location and enforce Corporate-only Admins (UAT_34). */
    private String locationHrmsId;

    private String locationName;
}
