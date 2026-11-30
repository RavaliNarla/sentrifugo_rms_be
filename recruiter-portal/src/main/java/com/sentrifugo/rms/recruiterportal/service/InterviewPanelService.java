package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.exception.ResourceNotFoundException;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.InterviewPanelEntity;
import com.sentrifugo.rms.db.entity.InterviewPanelMemberEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.repository.InterviewPanelMemberRepository;
import com.sentrifugo.rms.db.repository.InterviewPanelRepository;
import com.sentrifugo.rms.db.repository.InterviewRoundMetaRepository;
import com.sentrifugo.rms.db.repository.InterviewScheduleRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import com.sentrifugo.rms.recruiterportal.dto.InterviewPanelDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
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
    private final SecurityUtils securityUtils;

    @Transactional
    public InterviewPanelDTO create(InterviewPanelDTO dto) {
        if (interviewPanelRepository.existsByNameIgnoreCase(dto.getName())) {
            throw new CommonException("A panel with this name already exists.");
        }
        List<UserEntity> members = loadMembers(dto.getMemberIds());
        assertHomogeneousMemberRoles(members);
        UUID locationId = assertHomogeneousMemberLocations(members);
        String locationName = members.get(0).getLocationName();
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
        assertHomogeneousMemberRoles(members);
        UUID locationId = assertHomogeneousMemberLocations(members);
        String locationName = members.get(0).getLocationName();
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

    /** Panels are recruiter-only or committee-only — never mixed. */
    private void assertHomogeneousMemberRoles(List<UserEntity> users) {
        Set<String> roles = users.stream()
                .map(UserEntity::getRole)
                .filter(Objects::nonNull)
                .map(r -> r.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        if (roles.size() > 1) {
            throw new CommonException(
                    "A panel must contain only Recruiters or only Committee Members — mixed roles are not allowed.");
        }
    }

    /** All members must share the same work location; returns that location id. */
    private UUID assertHomogeneousMemberLocations(List<UserEntity> users) {
        Set<UUID> locationIds = users.stream()
                .map(UserEntity::getLocationId)
                .collect(Collectors.toSet());
        if (locationIds.contains(null)) {
            throw new CommonException(
                    "Every panel member must have a work location. Update the user from the HRMS directory first.");
        }
        if (locationIds.size() > 1) {
            throw new CommonException(
                    "A panel must contain members from only one location. Selected members span multiple plants.");
        }
        UUID locationId = locationIds.iterator().next();
        LocationScope actor = LocationScope.of(securityUtils.getCurrentUser());
        if (!actor.corporate() && actor.locationId() != null && !actor.locationId().equals(locationId)) {
            throw new CommonException("You can only create panels for your own work location.");
        }
        return locationId;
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

    /** All panels, optionally filtered by location (scheduling) and plant-scoped for plant users. */
    public List<InterviewPanelDTO> getAll(UUID locationId) {
        LocationScope scope = LocationScope.of(securityUtils.getCurrentUser());
        UUID effectiveLocation = locationId;
        if (!scope.corporate()) {
            effectiveLocation = scope.locationId();
        }
        List<InterviewPanelEntity> panels = effectiveLocation != null
                ? interviewPanelRepository.findByLocationIdOrderByNameAsc(effectiveLocation)
                : interviewPanelRepository.findAllByOrderByNameAsc();
        return panels.stream().map(this::toDto).collect(Collectors.toList());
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
        Map<UUID, String> userNames = userRepository.findAllById(
                members.stream().map(InterviewPanelMemberEntity::getUserId).collect(Collectors.toList())
        ).stream().collect(Collectors.toMap(UserEntity::getId, UserEntity::getName));

        return InterviewPanelDTO.builder()
                .id(panel.getId())
                .name(panel.getName())
                .locationId(panel.getLocationId())
                .locationName(panel.getLocationName())
                .memberIds(members.stream().map(InterviewPanelMemberEntity::getUserId).collect(Collectors.toList()))
                .memberNames(members.stream().map(m -> userNames.get(m.getUserId())).collect(Collectors.toList()))
                .hasSchedules(panelHasSchedules(panel.getId()))
                .build();
    }
}
