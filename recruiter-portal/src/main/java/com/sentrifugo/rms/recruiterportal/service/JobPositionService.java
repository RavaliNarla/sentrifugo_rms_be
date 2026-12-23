package com.sentrifugo.rms.recruiterportal.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.service.FileStorageService;
import com.sentrifugo.rms.common.service.UserLocationService;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.*;
import com.sentrifugo.rms.db.enums.EmploymentType;
import com.sentrifugo.rms.db.enums.HiringType;
import com.sentrifugo.rms.db.enums.PositionStatus;
import com.sentrifugo.rms.db.enums.RequisitionStatus;
import com.sentrifugo.rms.db.repository.*;
import com.sentrifugo.rms.recruiterportal.dto.JobPositionDTO;
import com.sentrifugo.rms.recruiterportal.dto.QualificationEducationDTO;
import com.sentrifugo.rms.recruiterportal.dto.QualificationGroupDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import com.sentrifugo.rms.common.util.IstTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobPositionService {

    private final JobPositionRepository jobPositionRepository;
    private final JobRequisitionRepository jobRequisitionRepository;
    private final DepartmentRepository departmentRepository;
    private final LocationRepository locationRepository;
    private final PositionTitleRepository positionTitleRepository;
    private final EducationQualificationRepository educationQualificationRepository;
    private final SpecializationRepository specializationRepository;
    private final CertificationRepository certificationRepository;
    private final ApprovedByRoleRepository approvedByRoleRepository;
    private final FileStorageService fileStorageService;
    private final SecurityUtils securityUtils;
    private final UserLocationService userLocationService;
    private final ManageRequisitionsScope manageRequisitionsScope;
    private final PlantDataAccess plantDataAccess;
    private final ObjectMapper objectMapper;

    private static final String APPROVAL_DOCS_FOLDER = "approval-docs";
    private static final String JD_DOCS_FOLDER = "jd-docs";

    @Transactional
    public JobPositionDTO create(JobPositionDTO dto, MultipartFile approvalDoc, MultipartFile jdDoc) {
        JobRequisitionEntity requisition = jobRequisitionRepository.findById(dto.getRequisitionId())
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        if (requisition.getStatus() != RequisitionStatus.NEW
                && requisition.getStatus() != RequisitionStatus.L1_REJECTED
                && requisition.getStatus() != RequisitionStatus.L2_REJECTED) {
            throw new CommonException("Positions can only be added while the requisition is editable (NEW/REJECTED).");
        }

        applyRequisitionScope(requisition, dto);
        applyPlantLocationScope(dto);
        manageRequisitionsScope.assertPosition(dto.getLocationId(), dto.getDepartmentId(), dto.getPositionTitleId());
        validateMandatoryFields(dto, jdDoc, null);

        if (jobPositionRepository.existsByRequisitionIdAndDepartmentIdAndLocationIdAndPositionTitleId(
                dto.getRequisitionId(), dto.getDepartmentId(), dto.getLocationId(), dto.getPositionTitleId())) {
            throw new CommonException("A position with this title already exists for this department and location under this requisition.");
        }

        JobPositionEntity entity = JobPositionEntity.builder()
                .requisitionId(dto.getRequisitionId())
                .status(PositionStatus.NEW)
                .build();
        applyFields(entity, dto);
        applyApprovalDoc(entity, dto, approvalDoc);
        applyJdDoc(entity, dto, jdDoc);

        return toDto(jobPositionRepository.save(entity));
    }

    @Transactional
    public JobPositionDTO update(UUID id, JobPositionDTO dto, MultipartFile approvalDoc, MultipartFile jdDoc) {
        JobPositionEntity entity = jobPositionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Position not found"));

        JobRequisitionEntity requisition = jobRequisitionRepository.findById(entity.getRequisitionId())
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        userLocationService.assertCanAccessLocation(securityUtils.getCurrentUser(), entity.getLocationId());
        applyRequisitionScope(requisition, dto);
        applyPlantLocationScope(dto);
        manageRequisitionsScope.assertPosition(dto.getLocationId(), dto.getDepartmentId(), dto.getPositionTitleId());
        validateMandatoryFields(dto, jdDoc, entity.getJdDocUrl());

        if (!entity.getDepartmentId().equals(dto.getDepartmentId())
                || !entity.getLocationId().equals(dto.getLocationId())
                || !entity.getPositionTitleId().equals(dto.getPositionTitleId())) {
            if (jobPositionRepository.existsByRequisitionIdAndDepartmentIdAndLocationIdAndPositionTitleId(
                    entity.getRequisitionId(), dto.getDepartmentId(), dto.getLocationId(), dto.getPositionTitleId())) {
                throw new CommonException("A position with this title already exists for this department and location under this requisition.");
            }
        }

        applyFields(entity, dto);
        applyApprovalDoc(entity, dto, approvalDoc);
        applyJdDoc(entity, dto, jdDoc);

        return toDto(jobPositionRepository.save(entity));
    }

    private void applyApprovalDoc(JobPositionEntity entity, JobPositionDTO dto, MultipartFile approvalDoc) {
        if (approvalDoc != null && !approvalDoc.isEmpty()) {
            entity.setApprovalDocUrl(fileStorageService.store(approvalDoc, APPROVAL_DOCS_FOLDER));
            return;
        }
        if (Boolean.TRUE.equals(dto.getClearApprovalDoc())) {
            fileStorageService.deleteQuietly(entity.getApprovalDocUrl());
            entity.setApprovalDocUrl(null);
        }
    }

    private void applyJdDoc(JobPositionEntity entity, JobPositionDTO dto, MultipartFile jdDoc) {
        if (jdDoc != null && !jdDoc.isEmpty()) {
            entity.setJdDocUrl(fileStorageService.storeShared(jdDoc, JD_DOCS_FOLDER));
            return;
        }
        if (Boolean.TRUE.equals(dto.getClearJdDoc())) {
            fileStorageService.deleteQuietly(entity.getJdDocUrl());
            entity.setJdDocUrl(null);
            return;
        }
        // Adopt master / reused JD path when no new upload (shared/ keys are readable by both portals).
        if (dto.getJdDocUrl() != null && !dto.getJdDocUrl().isBlank()) {
            entity.setJdDocUrl(dto.getJdDocUrl().trim());
        }
    }

    private void applyFields(JobPositionEntity entity, JobPositionDTO dto) {
        entity.setDepartmentId(dto.getDepartmentId());
        entity.setLocationId(dto.getLocationId());
        entity.setPositionTitleId(dto.getPositionTitleId());
        applyMasterSnapshots(entity, dto.getDepartmentId(), dto.getLocationId(), dto.getPositionTitleId());
        entity.setJobDescription(dto.getJobDescription());
        entity.setRolesResponsibilities(dto.getRolesResponsibilities());
        applyQualificationGroups(entity, dto);
        Integer minExp = dto.getMinExperienceYears() != null ? dto.getMinExperienceYears() : dto.getExperienceYears();
        Integer maxExp = dto.getMaxExperienceYears();
        entity.setMinExperienceYears(minExp);
        entity.setMaxExperienceYears(maxExp);
        // Keep legacy column in sync with min so older readers still see a value.
        entity.setExperienceYears(minExp);
        entity.setMinCtc(dto.getMinCtc());
        entity.setMaxCtc(dto.getMaxCtc());
        entity.setMedicalFitnessRequired(Boolean.TRUE.equals(dto.getMedicalFitnessRequired()));
        entity.setEmploymentType(dto.getEmploymentType() != null ? EmploymentType.valueOf(dto.getEmploymentType()) : EmploymentType.REGULAR);
        // Contractual Period only makes sense for CONTRACT employment - clear it otherwise so no stale value lingers.
        entity.setContractualPeriod(entity.getEmploymentType() == EmploymentType.CONTRACT ? dto.getContractualPeriod() : null);
        entity.setHiringType(dto.getHiringType() != null && !dto.getHiringType().isBlank()
                ? HiringType.valueOf(dto.getHiringType()) : null);
        entity.setVacancies(dto.getVacancies());
        entity.setApprovedById(dto.getApprovedById());
        entity.setApprovedByOtherText(dto.getApprovedById() == null ? null : dto.getApprovedByOtherText());
        entity.setApprovedOn(dto.getApprovedOn());
    }

    private void applyMasterSnapshots(
            JobPositionEntity entity, UUID departmentId, UUID locationId, UUID positionTitleId) {
        if (departmentId != null) {
            departmentRepository.findById(departmentId).ifPresent(dept -> {
                entity.setDepartmentHrmsId(dept.getHrmsId());
                entity.setDepartmentName(dept.getName());
            });
        }
        if (locationId != null) {
            locationRepository.findById(locationId).ifPresent(loc -> {
                entity.setLocationHrmsId(loc.getHrmsId());
                entity.setLocationName(loc.getName());
            });
        }
        if (positionTitleId != null) {
            positionTitleRepository.findById(positionTitleId).ifPresent(title -> {
                entity.setPositionTitleHrmsId(title.getHrmsId());
                entity.setPositionTitleName(title.getName());
            });
        }
    }

    /**
     * When the parent requisition scoped a department and/or location, force those onto the position
     * (UI locks the fields; this is the server-side guarantee).
     */
    private void applyRequisitionScope(JobRequisitionEntity requisition, JobPositionDTO dto) {
        if (requisition.getDepartmentId() != null) {
            if (dto.getDepartmentId() != null && !requisition.getDepartmentId().equals(dto.getDepartmentId())) {
                throw new CommonException("Department is fixed by this requisition and cannot be changed.");
            }
            dto.setDepartmentId(requisition.getDepartmentId());
        }
        // Plant-scoped reqs lock position location to header. Corporate creators may mix plants.
        if (requisition.getLocationId() != null
                && !LocationScope.of(securityUtils.getCurrentUser()).corporate()) {
            if (dto.getLocationId() != null && !requisition.getLocationId().equals(dto.getLocationId())) {
                throw new CommonException("Location is fixed by this requisition and cannot be changed.");
            }
            dto.setLocationId(requisition.getLocationId());
        }
    }

    /** Plant users may only create/edit positions for their own work location. */
    private void applyPlantLocationScope(JobPositionDTO dto) {
        dto.setLocationId(userLocationService.requireWritableLocationId(
                securityUtils.getCurrentUser(), dto.getLocationId()));
    }

    private boolean visibleToCurrentUser(JobPositionEntity entity) {
        LocationScope scope = LocationScope.of(securityUtils.getCurrentUser());
        return scope.corporate() || scope.canAccessLocation(entity.getLocationId());
    }

    private void validateMandatoryFields(JobPositionDTO dto, MultipartFile jdDoc, String existingJdUrl) {
        if (dto.getDepartmentId() == null || dto.getLocationId() == null || dto.getPositionTitleId() == null) {
            throw new CommonException("Department, Location and Position Title are required.");
        }
        boolean hasRoles = dto.getJobDescription() != null && !dto.getJobDescription().isBlank();
        boolean uploadingJd = jdDoc != null && !jdDoc.isEmpty();
        boolean keepingJd = existingJdUrl != null && !existingJdUrl.isBlank()
                && !Boolean.TRUE.equals(dto.getClearJdDoc());
        if (!hasRoles && !uploadingJd && !keepingJd) {
            throw new CommonException("Provide Roles & Responsibilities and/or a Job Description (JD) document.");
        }
        validateQualificationGroups(dto);
        // Min + max experience both mandatory (follow-up after Plant_07).
        Integer minExp = dto.getMinExperienceYears() != null ? dto.getMinExperienceYears() : dto.getExperienceYears();
        Integer maxExp = dto.getMaxExperienceYears();
        if (minExp == null) {
            throw new CommonException("Minimum experience (years) is required.");
        }
        if (maxExp == null) {
            throw new CommonException("Maximum experience (years) is required.");
        }
        if (minExp < 0 || minExp > 99) {
            throw new CommonException("Minimum experience must be between 0 and 99.");
        }
        if (maxExp < 0 || maxExp > 99) {
            throw new CommonException("Maximum experience must be between 0 and 99.");
        }
        if (maxExp < minExp) {
            throw new CommonException("Maximum experience cannot be less than minimum experience.");
        }
        // CTC optional (Plant_18); when both set, max must be >= min.
        BigDecimal minCtc = dto.getMinCtc();
        BigDecimal maxCtc = dto.getMaxCtc();
        if (minCtc != null && minCtc.compareTo(BigDecimal.ZERO) < 0) {
            throw new CommonException("Minimum CTC cannot be negative.");
        }
        if (maxCtc != null && maxCtc.compareTo(BigDecimal.ZERO) < 0) {
            throw new CommonException("Maximum CTC cannot be negative.");
        }
        if (minCtc != null && maxCtc != null && maxCtc.compareTo(minCtc) < 0) {
            throw new CommonException("Maximum CTC cannot be less than minimum CTC.");
        }
        if (dto.getVacancies() == null || dto.getVacancies() < 1) {
            throw new CommonException("Number of Positions to be Hired is required.");
        }
        if (dto.getEmploymentType() == null || dto.getEmploymentType().isBlank()) {
            throw new CommonException("Employment Type is required.");
        }
        if (dto.getHiringType() == null || dto.getHiringType().isBlank()) {
            throw new CommonException("Hiring type is required (New position or Replacement).");
        }
        try {
            HiringType.valueOf(dto.getHiringType());
        } catch (IllegalArgumentException ex) {
            throw new CommonException("Hiring type must be New position or Replacement.");
        }
        if (!Boolean.TRUE.equals(dto.getMedicalFitnessRequired())) {
            throw new CommonException("Medical Fitness Required must be checked.");
        }
        // Indent / approval fields are optional (Plant_03). Validate only when provided.
        if (dto.getApprovedOn() != null && dto.getApprovedOn().isAfter(IstTime.today())) {
            throw new CommonException("Approved On cannot be a future date.");
        }
        if (dto.getApprovedById() != null) {
            ApprovedByRoleEntity role = approvedByRoleRepository.findById(dto.getApprovedById()).orElse(null);
            if (role != null && "others".equalsIgnoreCase(role.getName())
                    && (dto.getApprovedByOtherText() == null || dto.getApprovedByOtherText().isBlank())) {
                throw new CommonException("Please enter the approver's name for 'Others'.");
            }
        }
    }

    public void delete(UUID id) {
        JobPositionEntity entity = jobPositionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Position not found"));
        userLocationService.assertCanAccessLocation(securityUtils.getCurrentUser(), entity.getLocationId());
        if (entity.getStatus() != PositionStatus.NEW) {
            throw new CommonException("Only positions in NEW status (not yet submitted/approved) can be deleted.");
        }
        jobPositionRepository.delete(entity);
    }

    public List<JobPositionDTO> getByRequisitionId(UUID requisitionId) {
        return getByRequisitionId(requisitionId, false);
    }

    public List<JobPositionDTO> getByRequisitionId(UUID requisitionId, boolean scoped) {
        JobRequisitionEntity requisition = jobRequisitionRepository.findById(requisitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        if (!plantDataAccess.isRequisitionVisible(requisition)) {
            return List.of();
        }
        var reqScope = scoped ? manageRequisitionsScope.current() : null;
        return jobPositionRepository.findByRequisitionId(requisitionId).stream()
                .filter(this::visibleToCurrentUser)
                .filter(p -> matchesManageScope(p, reqScope))
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    private boolean matchesManageScope(JobPositionEntity p, com.sentrifugo.rms.recruiterportal.dto.ManageRequisitionsScopeDTO scope) {
        if (scope == null) {
            return true;
        }
        if (scope.getLocationId() != null && !scope.getLocationId().equals(p.getLocationId())) {
            return false;
        }
        if (scope.getDepartmentId() != null && !scope.getDepartmentId().equals(p.getDepartmentId())) {
            return false;
        }
        if (scope.getPositionTitleId() != null && !scope.getPositionTitleId().equals(p.getPositionTitleId())) {
            return false;
        }
        return true;
    }

    public List<JobPositionDTO> getActiveByRequisitionId(UUID requisitionId) {
        JobRequisitionEntity requisition = jobRequisitionRepository.findById(requisitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Requisition not found"));
        if (!plantDataAccess.isRequisitionVisible(requisition)) {
            return List.of();
        }
        return jobPositionRepository.findByRequisitionIdAndStatus(requisitionId, PositionStatus.ACTIVE).stream()
                .filter(this::visibleToCurrentUser)
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    public JobPositionDTO getById(UUID id) {
        JobPositionEntity entity = jobPositionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Position not found"));
        userLocationService.assertCanAccessLocation(securityUtils.getCurrentUser(), entity.getLocationId());
        return toDto(entity);
    }

    private void validateQualificationGroups(JobPositionDTO dto) {
        List<QualificationGroupDTO> groups = sanitizeGroups(dto.getQualificationGroups());
        boolean hasEducation = groups.stream()
                .flatMap(g -> g.getEducations() == null ? java.util.stream.Stream.empty() : g.getEducations().stream())
                .anyMatch(e -> e.getEducationQualificationId() != null);
        if (!hasEducation) {
            throw new CommonException("At least one Education Requirement is required.");
        }
        dto.setQualificationGroups(groups);
    }

    private void applyQualificationGroups(JobPositionEntity entity, JobPositionDTO dto) {
        List<QualificationGroupDTO> groups = sanitizeGroups(dto.getQualificationGroups());
        try {
            entity.setQualificationGroupsJson(groups.isEmpty() ? null : objectMapper.writeValueAsString(groups));
        } catch (Exception ex) {
            throw new CommonException("Failed to save qualification groups: " + ex.getMessage());
        }
    }

    private static List<QualificationGroupDTO> sanitizeGroups(List<QualificationGroupDTO> raw) {
        List<QualificationGroupDTO> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (QualificationGroupDTO g : raw) {
            if (g == null) {
                continue;
            }
            List<QualificationEducationDTO> edus = new ArrayList<>();
            if (g.getEducations() != null) {
                for (QualificationEducationDTO e : g.getEducations()) {
                    if (e == null || e.getEducationQualificationId() == null) {
                        continue;
                    }
                    List<UUID> specs = e.getSpecializationIds() == null ? new ArrayList<>()
                            : e.getSpecializationIds().stream().filter(id -> id != null).distinct()
                            .collect(Collectors.toCollection(ArrayList::new));
                    List<UUID> certs = e.getCertificationIds() == null ? new ArrayList<>()
                            : e.getCertificationIds().stream().filter(id -> id != null).distinct()
                            .collect(Collectors.toCollection(ArrayList::new));
                    edus.add(QualificationEducationDTO.builder()
                            .educationQualificationId(e.getEducationQualificationId())
                            .specializationIds(specs)
                            .certificationIds(certs)
                            .build());
                }
            }
            if (edus.isEmpty()) {
                continue;
            }
            out.add(QualificationGroupDTO.builder().educations(edus).build());
        }
        return out;
    }

    private List<QualificationGroupDTO> readGroups(JobPositionEntity entity) {
        String json = entity.getQualificationGroupsJson();
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<QualificationGroupDTO> parsed = objectMapper.readValue(json, new TypeReference<>() {});
            return parsed != null ? parsed : new ArrayList<>();
        } catch (Exception ex) {
            log.warn("Could not parse qualification_groups for position {}: {}", entity.getId(), ex.getMessage());
            return new ArrayList<>();
        }
    }

    private List<QualificationGroupDTO> enrichGroupNames(
            List<QualificationGroupDTO> groups,
            Map<UUID, String> educationQualifications,
            Map<UUID, String> specializations,
            Map<UUID, String> certifications) {
        List<QualificationGroupDTO> enriched = new ArrayList<>();
        for (QualificationGroupDTO g : groups) {
            List<QualificationEducationDTO> edus = new ArrayList<>();
            if (g.getEducations() != null) {
                for (QualificationEducationDTO e : g.getEducations()) {
                    List<UUID> specIds = e.getSpecializationIds() == null ? List.of() : e.getSpecializationIds();
                    List<String> specNames = specIds.stream()
                            .map(specializations::get)
                            .filter(n -> n != null && !n.isBlank())
                            .collect(Collectors.toList());
                    List<UUID> certIds = e.getCertificationIds() == null ? List.of() : e.getCertificationIds();
                    List<String> certNames = certIds.stream()
                            .map(certifications::get)
                            .filter(n -> n != null && !n.isBlank())
                            .collect(Collectors.toList());
                    edus.add(QualificationEducationDTO.builder()
                            .educationQualificationId(e.getEducationQualificationId())
                            .educationQualificationName(educationQualifications.get(e.getEducationQualificationId()))
                            .specializationIds(new ArrayList<>(specIds))
                            .specializationNames(specNames)
                            .certificationIds(new ArrayList<>(certIds))
                            .certificationNames(certNames)
                            .build());
                }
            }
            enriched.add(QualificationGroupDTO.builder().educations(edus).build());
        }
        return enriched;
    }

    private JobPositionDTO toDto(JobPositionEntity entity) {
        Map<UUID, String> departments = departmentRepository.findAll().stream()
                .collect(Collectors.toMap(DepartmentEntity::getId, DepartmentEntity::getName));
        Map<UUID, String> locations = locationRepository.findAll().stream()
                .collect(Collectors.toMap(LocationEntity::getId, LocationEntity::getName));
        Map<UUID, String> positionTitles = positionTitleRepository.findAll().stream()
                .collect(Collectors.toMap(PositionTitleEntity::getId, PositionTitleEntity::getName));
        Map<UUID, String> educationQualifications = educationQualificationRepository.findAll().stream()
                .collect(Collectors.toMap(EducationQualificationEntity::getId, EducationQualificationEntity::getName));
        Map<UUID, String> specializations = specializationRepository.findAll().stream()
                .collect(Collectors.toMap(SpecializationEntity::getId, SpecializationEntity::getName));
        Map<UUID, String> certifications = certificationRepository.findAll().stream()
                .collect(Collectors.toMap(CertificationEntity::getId, CertificationEntity::getName));
        Map<UUID, String> approvedByRoles = approvedByRoleRepository.findAll().stream()
                .collect(Collectors.toMap(ApprovedByRoleEntity::getId, ApprovedByRoleEntity::getName));

        String departmentName = entity.getDepartmentName() != null
                ? entity.getDepartmentName() : departments.get(entity.getDepartmentId());
        String locationName = entity.getLocationName() != null
                ? entity.getLocationName() : locations.get(entity.getLocationId());
        String positionTitleName = entity.getPositionTitleName() != null
                ? entity.getPositionTitleName() : positionTitles.get(entity.getPositionTitleId());

        List<QualificationGroupDTO> groups = enrichGroupNames(
                readGroups(entity), educationQualifications, specializations, certifications);

        return JobPositionDTO.builder()
                .id(entity.getId())
                .requisitionId(entity.getRequisitionId())
                .departmentId(entity.getDepartmentId())
                .departmentName(departmentName)
                .locationId(entity.getLocationId())
                .locationName(locationName)
                .positionTitleId(entity.getPositionTitleId())
                .positionTitleName(positionTitleName)
                .jobDescription(entity.getJobDescription())
                .rolesResponsibilities(entity.getRolesResponsibilities())
                .qualificationGroups(groups)
                .experienceYears(entity.getMinExperienceYears() != null
                        ? entity.getMinExperienceYears() : entity.getExperienceYears())
                .minExperienceYears(entity.getMinExperienceYears() != null
                        ? entity.getMinExperienceYears() : entity.getExperienceYears())
                .maxExperienceYears(entity.getMaxExperienceYears())
                .minCtc(entity.getMinCtc())
                .maxCtc(entity.getMaxCtc())
                .medicalFitnessRequired(entity.getMedicalFitnessRequired())
                .contractualPeriod(entity.getContractualPeriod())
                .employmentType(entity.getEmploymentType() != null ? entity.getEmploymentType().name() : null)
                .hiringType(entity.getHiringType() != null ? entity.getHiringType().name() : null)
                .vacancies(entity.getVacancies())
                .jdDocUrl(entity.getJdDocUrl())
                .approvalDocUrl(entity.getApprovalDocUrl())
                .approvedById(entity.getApprovedById())
                .approvedByName(approvedByRoles.get(entity.getApprovedById()))
                .approvedByOtherText(entity.getApprovedByOtherText())
                .approvedOn(entity.getApprovedOn())
                .status(entity.getStatus().name())
                .build();
    }
}
