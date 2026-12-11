package com.jayakumar.ai_assistant_service.dto;

public record RetrievedChunk(
        String citationId,
        String documentId,
        String fileName,
        int chunkIndex,
        String text,
        double score) {
}
