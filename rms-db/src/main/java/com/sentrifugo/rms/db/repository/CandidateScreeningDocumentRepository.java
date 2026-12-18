package com.sentrifugo.rms.db.repository;

import com.sentrifugo.rms.db.entity.CandidateScreeningDocumentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CandidateScreeningDocumentRepository extends JpaRepository<CandidateScreeningDocumentEntity, UUID> {

    List<CandidateScreeningDocumentEntity> findByPackIdOrderByDocKeyAscSlotIndexAsc(UUID packId);

    Optional<CandidateScreeningDocumentEntity> findByPackIdAndDocKeyAndSlotIndex(UUID packId, String docKey, Integer slotIndex);

    List<CandidateScreeningDocumentEntity> findByPackIdAndDocKey(UUID packId, String docKey);

    /** Hard delete — screening files are discarded, not archived. */
    @Modifying(flushAutomatically = true)
    @Query(value = "DELETE FROM recruitment.candidate_screening_documents WHERE id IN (:ids)", nativeQuery = true)
    void hardDeleteByIds(@Param("ids") Collection<UUID> ids);

    /** Hard delete every row for a pack, including legacy soft-deleted rows. */
    @Modifying(flushAutomatically = true)
    @Query(value = "DELETE FROM recruitment.candidate_screening_documents WHERE pack_id = :packId", nativeQuery = true)
    void hardDeleteByPackId(@Param("packId") UUID packId);
}
