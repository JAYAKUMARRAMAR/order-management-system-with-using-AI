package com.jayakumar.ai_assistant_service.dto;

public record QdrantCollectionInfo(
        String collectionName,
        String status,
        String vectorName,
        int vectorSize,
        String distance) {
}
