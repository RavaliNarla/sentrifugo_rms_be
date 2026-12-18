package com.sentrifugo.rms.recruiterportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScreeningDocumentViewDTO {
    private UUID id;
    private String docKey;
    private Integer slotIndex;
    private String label;
    /** EMPLOYMENT, PREVIOUS or EDUCATION. */
    private String group;
    private String blobUrl;
    private String originalFilename;
    private LocalDateTime uploadedAt;
}
