package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import com.jayakumar.ai_assistant_service.client.OllamaClient;
import com.jayakumar.ai_assistant_service.dto.OllamaChatResponse;
import com.jayakumar.ai_assistant_service.dto.OllamaMessage;
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import org.junit.jupiter.api.Test;

class RagLiveWarmupSupportTest {

    @Test
    void warmupDisabledByDefaultDoesNotCallOllama() {
        OllamaClient ollamaClient = mock(OllamaClient.class);

        Map<String, Object> result =
                RagLiveWarmupSupport.execute(false, ollamaClient);

        assertEquals(false, result.get("enabled"));
        assertEquals(true, result.get("skipped"));
        assertEquals("disabled", result.get("failureClassification"));
        verify(ollamaClient, never()).chat(anyList());
    }

    @Test
    void warmupSuccessRecordsElapsedAndOllamaTiming() {
        OllamaClient ollamaClient = mock(OllamaClient.class);
        when(ollamaClient.chat(anyList())).thenReturn(new OllamaChatResponse(
                "qwen3:1.7b",
                new OllamaMessage("assistant", "RAG_WARMUP_OK"),
                true,
                1234L,
                100L,
                8,
                200L,
                12,
                300L));

        Map<String, Object> result =
                RagLiveWarmupSupport.execute(true, ollamaClient);

        assertEquals(true, result.get("enabled"));
        assertEquals(true, result.get("success"));
        assertEquals(false, result.get("skipped"));
        assertTrue(result.get("elapsedMillis") instanceof Long
                || result.get("elapsedMillis") instanceof Integer);
        assertEquals("RAG_WARMUP_OK", result.get("reply"));
        @SuppressWarnings("unchecked")
        Map<String, Object> timing =
                (Map<String, Object>) result.get("ollamaTiming");
        assertEquals(Long.valueOf(1234), timing.get("totalDuration"));
        verify(ollamaClient).chat(anyList());
    }

    @Test
    void warmupTimeoutIsReportedSeparately() {
        OllamaClient ollamaClient = mock(OllamaClient.class);
        when(ollamaClient.chat(anyList())).thenThrow(
                new OllamaClientException(
                        "Ollama request timed out",
                        new java.net.http.HttpTimeoutException(
                                "private timeout detail")));

        Map<String, Object> result =
                RagLiveWarmupSupport.execute(true, ollamaClient);

        assertEquals(false, result.get("success"));
        assertEquals("timeout", result.get("failureClassification"));
        assertTrue(result.get("sanitizedError").toString().contains("timed out"));
        assertFalse(result.get("sanitizedError").toString().contains("private"));
    }

    @Test
    void warmupConnectionFailureIsDistinctFromTimeout() {
        OllamaClient ollamaClient = mock(OllamaClient.class);
        when(ollamaClient.chat(anyList())).thenThrow(
                new OllamaClientException("Ollama server is unavailable"));

        Map<String, Object> result =
                RagLiveWarmupSupport.execute(true, ollamaClient);

        assertEquals(false, result.get("success"));
        assertEquals("connection_unavailable",
                result.get("failureClassification"));
    }

    @Test
    void warmupMissingTimingMetadataIsAccepted() {
        OllamaClient ollamaClient = mock(OllamaClient.class);
        when(ollamaClient.chat(anyList())).thenReturn(
                new OllamaChatResponse(
                        "qwen3:1.7b",
                        new OllamaMessage("assistant", "RAG_WARMUP_OK"),
                        true));

        Map<String, Object> result =
                RagLiveWarmupSupport.execute(true, ollamaClient);

        assertEquals(true, result.get("success"));
        @SuppressWarnings("unchecked")
        Map<String, Object> timing =
                (Map<String, Object>) result.get("ollamaTiming");
        assertEquals(null, timing.get("totalDuration"));
        assertEquals(null, timing.get("loadDuration"));
    }
}
