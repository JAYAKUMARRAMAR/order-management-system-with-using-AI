package com.jayakumar.ai_assistant_service.dto;

public record QdrantSearchResult(
        String pointId,
        double score,
        String documentId,
        String fileName,
        String contentType,
        int chunkIndex,
        String text,
        String versionStatus,
        String documentStatus) {
    public QdrantSearchResult(
            String pointId,
            double score,
            String documentId,
            String fileName,
            String contentType,
            int chunkIndex,
            String text) {
        this(
                pointId,
                score,
                documentId,
                fileName,
                contentType,
                chunkIndex,
                text,
                null,
                null);
    }
}
