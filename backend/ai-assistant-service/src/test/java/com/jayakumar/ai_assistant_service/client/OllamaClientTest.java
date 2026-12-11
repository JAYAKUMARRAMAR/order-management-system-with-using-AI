package com.jayakumar.ai_assistant_service.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.List;

import com.jayakumar.ai_assistant_service.config.OllamaProperties;
import com.jayakumar.ai_assistant_service.dto.OllamaChatResponse;
import com.jayakumar.ai_assistant_service.dto.OllamaGenerationOptions;
import com.jayakumar.ai_assistant_service.dto.OllamaMessage;
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OllamaClientTest {

    private static final String BASE_URL = "http://localhost:11434";
    private static final String MODEL = "qwen3:1.7b";

    @Test
    void postsNonStreamingChatAndMapsTheResponse() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaClient client = new OllamaClient(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/api/chat"))
                .andExpect(method(POST))
                .andExpect(content().json("""
                        {
                          "model": "qwen3:1.7b",
                          "messages": [{"role": "user", "content": "Hello"}],
                          "stream": false,
                          "think": false,
                          "options": {"num_predict": 256}
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "model": "qwen3:1.7b",
                          "message": {"role": "assistant", "content": "Hello there"},
                          "done": true,
                          "total_duration": 1234,
                          "load_duration": 100,
                          "prompt_eval_count": 8,
                          "prompt_eval_duration": 200,
                          "eval_count": 12,
                          "eval_duration": 300
                        }
                        """, MediaType.APPLICATION_JSON));

        OllamaChatResponse response = client.chat(List.of(new OllamaMessage("user", "Hello")));

        assertEquals(MODEL, response.model());
        assertEquals("assistant", response.message().role());
        assertEquals("Hello there", response.message().content());
        assertEquals(Boolean.TRUE, response.done());
        assertEquals(Long.valueOf(1234), response.totalDuration());
        assertEquals(Long.valueOf(100), response.loadDuration());
        assertEquals(Integer.valueOf(8), response.promptEvalCount());
        assertEquals(Long.valueOf(200), response.promptEvalDuration());
        assertEquals(Integer.valueOf(12), response.evalCount());
        assertEquals(Long.valueOf(300), response.evalDuration());
        server.verify();
    }

    @Test
    void postsConfiguredThinkingAndGenerationOverrides() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaProperties configuredProperties = properties();
        configuredProperties.setThink(true);
        configuredProperties.setNumPredict(64);
        OllamaClient client = new OllamaClient(builder.build(), configuredProperties);

        server.expect(requestTo(BASE_URL + "/api/chat"))
                .andExpect(method(POST))
                .andExpect(content().json("""
                        {
                          "model": "qwen3:1.7b",
                          "messages": [{"role": "user", "content": "Hello"}],
                          "stream": false,
                          "think": true,
                          "options": {"num_predict": 64}
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "model": "qwen3:1.7b",
                          "message": {"role": "assistant", "content": "Hello"},
                          "done": true
                        }
                        """, MediaType.APPLICATION_JSON));

        client.chat(List.of(new OllamaMessage("user", "Hello")));

        server.verify();
    }

    @Test
    void postsChatWithPerRequestThinkingAndGenerationOptions() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaClient client = new OllamaClient(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/api/chat"))
                .andExpect(method(POST))
                .andExpect(content().json("""
                        {
                          "model": "qwen3:1.7b",
                          "messages": [{"role": "user", "content": "Hello"}],
                          "stream": false,
                          "think": false,
                          "options": {"num_predict": 32}
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "model": "qwen3:1.7b",
                          "message": {"role": "assistant", "content": "Hello"},
                          "done": true
                        }
                        """, MediaType.APPLICATION_JSON));

        client.chat(
                List.of(new OllamaMessage("user", "Hello")),
                false,
                new OllamaGenerationOptions(32));

        server.verify();
    }

    @Test
    void convertsHttpErrorsToSanitizedClientException() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaClient client = new OllamaClient(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/api/chat"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("internal response detail"));

        OllamaClientException exception = assertThrows(
                OllamaClientException.class,
                () -> client.chat(List.of(new OllamaMessage("user", "Hello"))));

        assertEquals("Ollama returned HTTP status 500", exception.getMessage());
        assertFalse(exception.getMessage().contains("internal response detail"));
        server.verify();
    }

    @Test
    void convertsConnectionFailuresToSanitizedClientException() {
        OllamaClient client = clientWithRequestFailure(new IOException("private connection detail"));

        OllamaClientException exception = assertThrows(
                OllamaClientException.class,
                () -> client.chat(List.of(new OllamaMessage("user", "Hello"))));

        assertEquals("Ollama server is unavailable", exception.getMessage());
    }

    @Test
    void convertsTimeoutFailuresToSanitizedClientException() {
        OllamaClient client = clientWithRequestFailure(
                new HttpTimeoutException("private timeout detail"));

        OllamaClientException exception = assertThrows(
                OllamaClientException.class,
                () -> client.chat(List.of(new OllamaMessage("user", "Hello"))));

        assertEquals("Ollama request timed out", exception.getMessage());
        assertNotNull(exception.getCause());
        assertTrue(hasCause(exception.getCause(), HttpTimeoutException.class));
        assertFalse(exception.getMessage().contains("private timeout detail"));
    }

    @Test
    void rejectsEmptyResponseWithoutInventingAReply() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaClient client = new OllamaClient(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/api/chat"))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        OllamaClientException exception = assertThrows(
                OllamaClientException.class,
                () -> client.chat(List.of(new OllamaMessage("user", "Hello"))));

        assertEquals("Ollama returned an empty or invalid response", exception.getMessage());
        server.verify();
    }

    private static OllamaClient clientWithRequestFailure(IOException failure) {
        ClientHttpRequestFactory requestFactory = (uri, method) -> {
            throw failure;
        };
        RestClient restClient = RestClient.builder()
                .baseUrl(BASE_URL)
                .requestFactory(requestFactory)
                .build();
        return new OllamaClient(restClient, properties());
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> expectedType) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (expectedType.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    private static OllamaProperties properties() {
        OllamaProperties properties = new OllamaProperties();
        properties.setBaseUrl(BASE_URL);
        properties.setModel(MODEL);
        return properties;
    }
}
