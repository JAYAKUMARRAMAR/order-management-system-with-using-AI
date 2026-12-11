package com.jayakumar.ai_assistant_service.dto;

import java.util.UUID;

public record DocumentIngestionResponse(
        UUID documentId,
        String fileName,
        String contentType,
        int chunkCount) {
}
