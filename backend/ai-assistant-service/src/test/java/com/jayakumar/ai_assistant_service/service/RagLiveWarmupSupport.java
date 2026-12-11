package com.jayakumar.ai_assistant_service.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.jayakumar.ai_assistant_service.client.OllamaClient;
import com.jayakumar.ai_assistant_service.dto.OllamaChatResponse;
import com.jayakumar.ai_assistant_service.dto.OllamaMessage;

final class RagLiveWarmupSupport {

    private RagLiveWarmupSupport() {
    }

    static Map<String, Object> execute(
            boolean enabled,
            OllamaClient ollamaClient) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", enabled);
        if (!enabled) {
            result.put("success", false);
            result.put("skipped", true);
            result.put("elapsedMillis", 0L);
            result.put("failureClassification", "disabled");
            result.put("sanitizedError", null);
            return result;
        }

        long start = System.nanoTime();
        try {
            OllamaChatResponse response = ollamaClient.chat(List.of(
                    new OllamaMessage(
                            "user",
                            "Reply exactly with: RAG_WARMUP_OK")));
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            result.put("success", true);
            result.put("skipped", false);
            result.put("elapsedMillis", elapsedMillis);
            result.put("failureClassification", null);
            result.put("sanitizedError", null);
            result.put("expectedReply", "RAG_WARMUP_OK");
            if (response != null) {
                result.put("reply",
                        response.message() == null
                                ? null
                                : response.message().content());
                result.put("ollamaTiming", ollamaTiming(response));
            }
            return result;
        } catch (RuntimeException exception) {
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            result.put("success", false);
            result.put("skipped", false);
            result.put("elapsedMillis", elapsedMillis);
            result.put("failureClassification",
                    RagEvaluationChecker.generationDiagnostics(
                            exception,
                            elapsedMillis).get("failureType"));
            result.put("sanitizedError", exception.getMessage());
            result.put("ollamaTiming", Map.of());
            return result;
        }
    }

    static Map<String, Object> ollamaTiming(OllamaChatResponse response) {
        Map<String, Object> timing = new LinkedHashMap<>();
        timing.put("totalDuration", response.totalDuration());
        timing.put("loadDuration", response.loadDuration());
        timing.put("promptEvalCount", response.promptEvalCount());
        timing.put("promptEvalDuration", response.promptEvalDuration());
        timing.put("evalCount", response.evalCount());
        timing.put("evalDuration", response.evalDuration());
        return timing;
    }
}
