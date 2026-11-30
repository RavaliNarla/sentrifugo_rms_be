package com.sentrifugo.rms.db.repository;

import com.sentrifugo.rms.db.entity.InterviewPanelEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface InterviewPanelRepository extends JpaRepository<InterviewPanelEntity, UUID> {
    List<InterviewPanelEntity> findAllByOrderByNameAsc();

    List<InterviewPanelEntity> findByLocationIdOrderByNameAsc(UUID locationId);

    boolean existsByNameIgnoreCase(String name);

    @Query("SELECT p FROM InterviewPanelEntity p WHERE :search IS NULL OR :search = '' OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<InterviewPanelEntity> search(@Param("search") String search, Pageable pageable);

    @Query("SELECT p FROM InterviewPanelEntity p WHERE p.locationId = :locationId AND "
            + "(:search IS NULL OR :search = '' OR LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')))")
    Page<InterviewPanelEntity> searchForLocation(
            @Param("search") String search,
            @Param("locationId") UUID locationId,
            Pageable pageable);
}
