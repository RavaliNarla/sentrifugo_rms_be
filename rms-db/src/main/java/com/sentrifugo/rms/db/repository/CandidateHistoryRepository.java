package com.sentrifugo.rms.db.repository;

import com.sentrifugo.rms.db.entity.CandidateHistoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CandidateHistoryRepository extends JpaRepository<CandidateHistoryEntity, UUID> {

    List<CandidateHistoryEntity> findByCandidateIdOrderByOccurredAtAsc(UUID candidateId);

    Optional<CandidateHistoryEntity> findFirstByCandidateIdAndCategoryOrderByOccurredAtDesc(UUID candidateId, String category);

    Optional<CandidateHistoryEntity> findFirstByCandidateIdOrderByOccurredAtAsc(UUID candidateId);

    boolean existsBySource(String source);
}
