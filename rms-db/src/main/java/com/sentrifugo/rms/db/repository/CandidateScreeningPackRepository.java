package com.sentrifugo.rms.db.repository;

import com.sentrifugo.rms.db.entity.CandidateScreeningPackEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CandidateScreeningPackRepository extends JpaRepository<CandidateScreeningPackEntity, UUID> {

    Optional<CandidateScreeningPackEntity> findByCandidateId(UUID candidateId);

    Optional<CandidateScreeningPackEntity> findByAccessToken(UUID accessToken);

    List<CandidateScreeningPackEntity> findByPositionIdOrderByInvitedAtDesc(UUID positionId);

    /** Row lock so candidate submit and recruiter actions (review / restart / cancel) never interleave. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CandidateScreeningPackEntity p where p.accessToken = :token")
    Optional<CandidateScreeningPackEntity> lockByAccessToken(@Param("token") UUID token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CandidateScreeningPackEntity p where p.candidateId = :candidateId")
    Optional<CandidateScreeningPackEntity> lockByCandidateId(@Param("candidateId") UUID candidateId);

    /** Hard delete so candidate_id (unique) can be invited again later. */
    @Modifying(flushAutomatically = true)
    @Query(value = "DELETE FROM recruitment.candidate_screening_packs WHERE id = :id", nativeQuery = true)
    void hardDeleteById(@Param("id") UUID id);
}
