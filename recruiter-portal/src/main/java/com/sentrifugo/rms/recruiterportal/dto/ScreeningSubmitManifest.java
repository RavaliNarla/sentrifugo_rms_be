package com.sentrifugo.rms.recruiterportal.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * Describes the candidate's full submission. Each item either keeps an already submitted file
 * ({@code keepDocumentId}) or points to a new multipart part ({@code filePart}).
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class ScreeningSubmitManifest {

    private Boolean stillEmployed;
    private List<Item> items;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Item {
        private String docKey;
        private Integer slotIndex;
        private UUID keepDocumentId;
        private String filePart;
    }
}
