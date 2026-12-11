package com.jayakumar.ai_assistant_service.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OllamaChatDtoTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void mapsChatRequestToOllamaJson() throws Exception {
        OllamaChatRequest request = new OllamaChatRequest(
                "qwen3:1.7b",
                List.of(new OllamaMessage("user", "Summarize this task")),
                false);

        String json = jsonMapper.writeValueAsString(request);

        assertEquals(
                "{\"model\":\"qwen3:1.7b\",\"messages\":[{\"role\":\"user\","
                        + "\"content\":\"Summarize this task\"}],\"stream\":false}",
                json);
    }

    @Test
    void mapsOptionalChatControlsToOllamaJson() throws Exception {
        OllamaChatRequest request = new OllamaChatRequest(
                "qwen3:1.7b",
                List.of(new OllamaMessage("user", "Reply exactly")),
                false,
                false,
                new OllamaGenerationOptions(32));

        String json = jsonMapper.writeValueAsString(request);

        assertEquals(
                "{\"model\":\"qwen3:1.7b\",\"messages\":[{\"role\":\"user\","
                        + "\"content\":\"Reply exactly\"}],\"stream\":false,"
                        + "\"think\":false,\"options\":{\"num_predict\":32}}",
                json);
    }

    @Test
    void mapsOllamaJsonToChatResponse() throws Exception {
        String json = """
                {
                  "model": "qwen3:1.7b",
                  "message": {
                    "role": "assistant",
                    "content": "Task summary"
                  },
                  "done": true
                }
                """;

        OllamaChatResponse response = jsonMapper.readValue(json, OllamaChatResponse.class);

        assertEquals("qwen3:1.7b", response.model());
        assertEquals("assistant", response.message().role());
        assertEquals("Task summary", response.message().content());
        assertEquals(Boolean.TRUE, response.done());
    }

    @Test
    void acceptsMissingAndPresentOptionalChatTimingMetadata() throws Exception {
        String missingJson = """
                {
                  "model":"qwen3:1.7b",
                  "message":{"role":"assistant","content":"ok"},
                  "done":true
                }
                """;
        OllamaChatResponse missing =
                jsonMapper.readValue(missingJson, OllamaChatResponse.class);
        assertEquals(null, missing.totalDuration());
        assertEquals(null, missing.loadDuration());
        assertEquals(null, missing.promptEvalCount());

        String timingJson = """
                {
                  "model":"qwen3:1.7b",
                  "message":{"role":"assistant","content":"RAG_WARMUP_OK"},
                  "done":true,
                  "total_duration":1234,
                  "load_duration":100,
                  "prompt_eval_count":8,
                  "prompt_eval_duration":200,
                  "eval_count":12,
                  "eval_duration":300
                }
                """;
        OllamaChatResponse timed =
                jsonMapper.readValue(timingJson, OllamaChatResponse.class);
        assertEquals(Long.valueOf(1234), timed.totalDuration());
        assertEquals(Long.valueOf(100), timed.loadDuration());
        assertEquals(Integer.valueOf(8), timed.promptEvalCount());
        assertEquals(Long.valueOf(200), timed.promptEvalDuration());
        assertEquals(Integer.valueOf(12), timed.evalCount());
        assertEquals(Long.valueOf(300), timed.evalDuration());
    }
}
