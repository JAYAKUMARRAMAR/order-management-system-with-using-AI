package com.jayakumar.ai_assistant_service.service;

import java.util.List;

import com.jayakumar.ai_assistant_service.dto.OllamaMessage;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;

public record BuiltAiPrompt(
        List<OllamaMessage> messages,
        List<RetrievedChunk> sources) {

    public BuiltAiPrompt {
        messages = List.copyOf(messages);
        sources = List.copyOf(sources);
    }
}
