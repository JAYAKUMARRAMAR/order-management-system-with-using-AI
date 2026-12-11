package com.jayakumar.ai_assistant_service.dto;

import java.util.List;
import java.util.UUID;

public record QdrantDocumentChunk(
        UUID pointId,
        UUID documentId,
        List<Double> vector,
        String fileName,
        String contentType,
        int chunkIndex,
        String text,
        String versionStatus,
        String documentStatus) {
    public QdrantDocumentChunk(
            UUID pointId,
            UUID documentId,
            List<Double> vector,
            String fileName,
            String contentType,
            int chunkIndex,
            String text) {
        this(
                pointId,
                documentId,
                vector,
                fileName,
                contentType,
                chunkIndex,
                text,
                null,
                null);
    }
}
