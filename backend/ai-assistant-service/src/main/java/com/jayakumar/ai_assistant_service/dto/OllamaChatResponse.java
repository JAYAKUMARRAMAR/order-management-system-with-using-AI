package com.jayakumar.ai_assistant_service.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record OllamaChatResponse(
        String model,
        OllamaMessage message,
        Boolean done,
        @JsonProperty("total_duration") Long totalDuration,
        @JsonProperty("load_duration") Long loadDuration,
        @JsonProperty("prompt_eval_count") Integer promptEvalCount,
        @JsonProperty("prompt_eval_duration") Long promptEvalDuration,
        @JsonProperty("eval_count") Integer evalCount,
        @JsonProperty("eval_duration") Long evalDuration) {

    public OllamaChatResponse(
            String model,
            OllamaMessage message,
            Boolean done) {
        this(model, message, done, null, null, null, null, null, null);
    }
}
