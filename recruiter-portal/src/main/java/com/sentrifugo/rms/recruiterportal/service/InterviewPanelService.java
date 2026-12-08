package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.InterviewPanelEntity;
import com.sentrifugo.rms.db.entity.InterviewPanelMemberEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.entity.LocationEntity;
import com.sentrifugo.rms.db.repository.InterviewPanelMemberRepository;
import com.sentrifugo.rms.db.repository.InterviewPanelRepository;
import com.sentrifugo.rms.db.repository.InterviewRoundMetaRepository;
import com.sentrifugo.rms.db.repository.InterviewScheduleRepository;
import com.sentrifugo.rms.db.repository.LocationRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import com.sentrifugo.rms.recruiterportal.dto.InterviewPanelDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class InterviewPanelService {

    private final InterviewPanelRepository interviewPanelRepository;
    private final InterviewPanelMemberRepository interviewPanelMemberRepository;
    private final UserRepository userRepository;
    private final InterviewScheduleRepository interviewScheduleRepository;
    private final InterviewRoundMetaRepository interviewRoundMetaRepository;
    private final LocationRepository locationRepository;
    private final SecurityUtils securityUtils;

    @Transactional
    public InterviewPanelDTO create(InterviewPanelDTO dto) {
        if (interviewPanelRepository.existsByNameIgnoreCase(dto.getName())) {
            throw new CommonException("A panel with this name already exists.");
        }
        List<UserEntity> members = loadMembers(dto.getMemberIds());
        assertInterviewersOnly(members);
        UUID locationId = assertPanelCompositionAbc(members);
        String locationName = resolveCompositionLocationLabel(members);
        rejectIfDuplicateMemberSet(dto.getMemberIds(), null);
        InterviewPanelEntity panel = interviewPanelRepository.save(InterviewPanelEntity.builder()
                .name(dto.getName())
                .locationId(locationId)
                .locationName(locationName)
                .build());
        saveMembers(panel.getId(), dto.getMemberIds());
        return toDto(panel);
    }

    @Transactional
    public InterviewPanelDTO update(UUID id, InterviewPanelDTO dto) {
        InterviewPanelEntity panel = interviewPanelRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Panel not found"));
        if (panelHasSchedules(id)) {
            throw new CommonException("Cannot edit a panel that already has interview schedules.");
        }
        List<UserEntity> members = loadMembers(dto.getMemberIds());
        assertInterviewersOnly(members);
        UUID locationId = assertPanelCompositionAbc(members);
        String locationName = resolveCompositionLocationLabel(members);
        rejectIfDuplicateMemberSet(dto.getMemberIds(), id);
        panel.setName(dto.getName());
        panel.setLocationId(locationId);
        panel.setLocationName(locationName);
        interviewPanelRepository.save(panel);
        interviewPanelMemberRepository.deleteAll(interviewPanelMemberRepository.findByPanelId(id));
        saveMembers(id, dto.getMemberIds());
        return toDto(panel);
    }

    private List<UserEntity> loadMembers(List<UUID> memberIds) {
        if (memberIds == null || memberIds.isEmpty()) {
            throw new CommonException("At least one panel member is required.");
        }
        List<UserEntity> users = userRepository.findAllById(memberIds);
        if (users.size() != memberIds.stream().distinct().count()) {
            throw new CommonException("One or more selected panel members were not found.");
        }
        return users;
    }

    /**
     * Display label under panel name: plant only, Corporate Office only, or
     * {@code CORPORATE OFFICE + {plant}} for mixed panels.
     */
    private static String resolveCompositionLocationLabel(List<UserEntity> members) {
        String corpName = null;
        String plantName = null;
        for (UserEntity u : members) {
            LocationScope scope = LocationScope.of(u);
            if (scope.corporate()) {
                if (corpName == null) {
                    String n = u.getLocationName();
                    corpName = (n != null && !n.isBlank()) ? n.trim() : "CORPORATE OFFICE";
                }
            } else if (plantName == null) {
                String n = u.getLocationName();
                if (n != null && !n.isBlank()) {
                    plantName = n.trim();
                }
            }
        }
        if (corpName != null && plantName != null) {
            return corpName + " + " + plantName;
        }
        if (corpName != null) {
            return corpName;
        }
        return plantName;
    }

    private void assertInterviewersOnly(List<UserEntity> users) {
        for (UserEntity u : users) {
            if (!Boolean.TRUE.equals(u.getPrivInterviewer())) {
                throw new CommonException(
                        "Panel members must have the Interviewer privilege. Remove "
                                + (u.getName() != null ? u.getName() : "a selected user") + ".");
            }
        }
    }

    /**
     * Panel compositions: (a) all Corporate, (b) Corporate + exactly one plant, (c) exactly one plant.
     * Returns plant location when present, otherwise corporate.
     */
    private UUID assertPanelCompositionAbc(List<UserEntity> users) {
        if (users.stream().anyMatch(u -> u.getLocationId() == null)) {
            throw new CommonException(
                    "Every panel member must have a work location. Update the user from the HRMS directory first.");
        }
        Set<UUID> plantLocs = new HashSet<>();
        UUID corporateLoc = null;
        for (UserEntity u : users) {
            LocationScope scope = LocationScope.of(u);
            if (scope.corporate()) {
                corporateLoc = u.getLocationId();
            } else {
                plantLocs.add(u.getLocationId());
            }
        }
        if (plantLocs.size() > 1) {
            throw new CommonException(
                    "A panel may include Corporate interviewers plus members from at most one plant, or one plant only.");
        }
        LocationScope actor = LocationScope.of(securityUtils.getCurrentUser());
        UUID panelLoc = plantLocs.isEmpty() ? corporateLoc : plantLocs.iterator().next();
        if (!actor.corporate() && actor.locationId() != null && !actor.locationId().equals(panelLoc)) {
            throw new CommonException("You can only create panels for your own work location.");
        }
        return panelLoc;
    }

    private void rejectIfDuplicateMemberSet(List<UUID> memberIds, UUID excludePanelId) {
        Set<UUID> incoming = new HashSet<>(memberIds);
        List<InterviewPanelEntity> allPanels = interviewPanelRepository.findAll();
        List<UUID> candidateIds = allPanels.stream()
                .map(InterviewPanelEntity::getId)
                .filter(pid -> excludePanelId == null || !pid.equals(excludePanelId))
                .collect(Collectors.toList());
        if (candidateIds.isEmpty()) {
            return;
        }
        Map<UUID, Set<UUID>> membersByPanel = interviewPanelMemberRepository.findByPanelIdIn(candidateIds).stream()
                .collect(Collectors.groupingBy(
                        InterviewPanelMemberEntity::getPanelId,
                        Collectors.mapping(InterviewPanelMemberEntity::getUserId, Collectors.toSet())
                ));
        for (InterviewPanelEntity candidate : allPanels) {
            if (excludePanelId != null && candidate.getId().equals(excludePanelId)) {
                continue;
            }
            Set<UUID> existingMembers = membersByPanel.getOrDefault(candidate.getId(), Set.of());
            if (existingMembers.equals(incoming)) {
                throw new CommonException(
                        "A panel with these exact members already exists: \"" + candidate.getName() + "\". Use the existing panel instead."
                );
            }
        }
    }

    @Transactional
    public void delete(UUID id) {
        if (panelHasSchedules(id)) {
            throw new CommonException("Cannot delete a panel that already has interview schedules.");
        }
        interviewPanelMemberRepository.deleteAll(interviewPanelMemberRepository.findByPanelId(id));
        interviewPanelRepository.deleteById(id);
    }

    private boolean panelHasSchedules(UUID panelId) {
        return interviewScheduleRepository.existsByPanelId(panelId)
                || interviewRoundMetaRepository.existsByPanelId(panelId);
    }

    /**
     * All panels, optionally filtered by location (scheduling) and plant-scoped for plant users.
     * Corporate actor scheduling a plant job also gets Corporate Office panels (corp-only interview option).
     */
    public List<InterviewPanelDTO> getAll(UUID locationId) {
        LocationScope scope = LocationScope.of(securityUtils.getCurrentUser());
        UUID effectiveLocation = locationId;
        if (!scope.corporate()) {
            effectiveLocation = scope.locationId();
        }
        if (effectiveLocation == null) {
            return interviewPanelRepository.findAllByOrderByNameAsc().stream().map(this::toDto).collect(Collectors.toList());
        }
        Map<UUID, InterviewPanelEntity> byId = new LinkedHashMap<>();
        for (InterviewPanelEntity p : interviewPanelRepository.findByLocationIdOrderByNameAsc(effectiveLocation)) {
            byId.put(p.getId(), p);
        }
        if (scope.corporate() && !isCorporateLocationId(effectiveLocation)) {
            UUID corporateId = resolveCorporateLocationId();
            if (corporateId != null && !corporateId.equals(effectiveLocation)) {
                for (InterviewPanelEntity p : interviewPanelRepository.findByLocationIdOrderByNameAsc(corporateId)) {
                    byId.putIfAbsent(p.getId(), p);
                }
            }
        }
        return byId.values().stream().map(this::toDto).collect(Collectors.toList());
    }

    private UUID resolveCorporateLocationId() {
        return locationRepository.findAll().stream()
                .filter(l -> LocationScope.isCorporateLocation(l.getName(), l.getCode()))
                .map(LocationEntity::getId)
                .findFirst()
                .orElse(null);
    }

    private boolean isCorporateLocationId(UUID locationId) {
        if (locationId == null) {
            return false;
        }
        LocationEntity loc = locationRepository.findById(locationId).orElse(null);
        return loc != null && LocationScope.isCorporateLocation(loc.getName(), loc.getCode());
    }

    public Page<InterviewPanelDTO> search(String search, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "name"));
        LocationScope scope = LocationScope.of(securityUtils.getCurrentUser());
        if (!scope.corporate() && scope.locationId() != null) {
            return interviewPanelRepository.searchForLocation(search, scope.locationId(), pageRequest).map(this::toDto);
        }
        return interviewPanelRepository.search(search, pageRequest).map(this::toDto);
    }

    private void saveMembers(UUID panelId, List<UUID> memberIds) {
        List<InterviewPanelMemberEntity> members = memberIds.stream()
                .map(userId -> InterviewPanelMemberEntity.builder().panelId(panelId).userId(userId).build())
                .collect(Collectors.toList());
        interviewPanelMemberRepository.saveAll(members);
    }

    private InterviewPanelDTO toDto(InterviewPanelEntity panel) {
        List<InterviewPanelMemberEntity> members = interviewPanelMemberRepository.findByPanelId(panel.getId());
        List<UUID> memberIds = members.stream().map(InterviewPanelMemberEntity::getUserId).collect(Collectors.toList());
        List<UserEntity> users = userRepository.findAllById(memberIds);
        Map<UUID, UserEntity> usersById = users.stream().collect(Collectors.toMap(UserEntity::getId, u -> u, (a, b) -> a));
        String locationLabel = resolveCompositionLocationLabel(users);
        if (locationLabel == null || locationLabel.isBlank()) {
            locationLabel = panel.getLocationName();
        }

        return InterviewPanelDTO.builder()
                .id(panel.getId())
                .name(panel.getName())
                .locationId(panel.getLocationId())
                .locationName(locationLabel)
                .memberIds(memberIds)
                .memberNames(memberIds.stream()
                        .map(usersById::get)
                        .map(u -> u != null ? u.getName() : null)
                        .collect(Collectors.toList()))
                .hasSchedules(panelHasSchedules(panel.getId()))
                .build();
    }
}
