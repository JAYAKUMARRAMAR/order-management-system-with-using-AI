package com.jayakumar.ai_assistant_service.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

public record OllamaEmbeddingResponse(
        String model,
        List<List<Double>> embeddings,
        @JsonProperty("total_duration") Long totalDuration,
        @JsonProperty("load_duration") Long loadDuration,
        @JsonProperty("prompt_eval_count") Integer promptEvalCount) {
}
