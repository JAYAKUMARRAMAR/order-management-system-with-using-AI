package com.jayakumar.ai_assistant_service.dto;

import java.util.List;

public record OllamaEmbeddingRequest(String model, List<String> input) {
}
