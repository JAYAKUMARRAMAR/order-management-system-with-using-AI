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
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OllamaEmbeddingClientTest {

    private static final String BASE_URL = "http://localhost:11434";

    @Test
    void postsBatchedInputsAndPreservesEmbeddingOrder() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaEmbeddingClient client = new OllamaEmbeddingClient(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/api/embed"))
                .andExpect(method(POST))
                .andExpect(content().json("""
                        {
                          "model": "nomic-embed-text",
                          "input": ["first chunk", "second chunk"]
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "model": "nomic-embed-text",
                          "embeddings": [[0.1, 0.2], [0.3, 0.4]],
                          "total_duration": 1234,
                          "load_duration": 100,
                          "prompt_eval_count": 8
                        }
                        """, MediaType.APPLICATION_JSON));

        List<List<Double>> embeddings =
                client.embed(List.of("first chunk", "second chunk"));

        assertEquals(
                List.of(List.of(0.1, 0.2), List.of(0.3, 0.4)),
                embeddings);
        server.verify();
    }

    @Test
    void usesConfiguredEmbeddingModel() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaProperties properties = properties();
        properties.setEmbeddingModel("custom-embedding-model");
        OllamaEmbeddingClient client = new OllamaEmbeddingClient(builder.build(), properties);

        server.expect(requestTo(BASE_URL + "/api/embed"))
                .andExpect(content().json("""
                        {
                          "model": "custom-embedding-model",
                          "input": ["text to embed"]
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "model": "custom-embedding-model",
                          "embeddings": [[0.5, 0.6]]
                        }
                        """, MediaType.APPLICATION_JSON));

        assertEquals(List.of(List.of(0.5, 0.6)), client.embed(List.of("text to embed")));
        server.verify();
    }

    @Test
    void rejectsNullEmptyAndBlankInputsBeforeSendingRequest() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaEmbeddingClient client = new OllamaEmbeddingClient(builder.build(), properties());

        assertThrows(IllegalArgumentException.class, () -> client.embed(null));
        assertThrows(IllegalArgumentException.class, () -> client.embed(List.of()));
        assertThrows(IllegalArgumentException.class, () -> client.embed(List.of(" ")));
        server.verify();
    }

    @Test
    void rejectsResponseCountMismatchWithoutExposingResponseData() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaEmbeddingClient client = new OllamaEmbeddingClient(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/api/embed"))
                .andRespond(withSuccess("""
                        {
                          "model": "nomic-embed-text",
                          "embeddings": [[0.1, 0.2]],
                          "private_response_detail": "not for logs"
                        }
                        """, MediaType.APPLICATION_JSON));

        OllamaClientException exception = assertThrows(
                OllamaClientException.class,
                () -> client.embed(List.of("first", "second")));

        assertEquals("Ollama returned an invalid embedding response", exception.getMessage());
        assertFalse(exception.getMessage().contains("not for logs"));
        server.verify();
    }

    @Test
    void convertsHttpErrorsToSanitizedClientException() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OllamaEmbeddingClient client = new OllamaEmbeddingClient(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/api/embed"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("private response detail"));

        OllamaClientException exception = assertThrows(
                OllamaClientException.class,
                () -> client.embed(List.of("text")));

        assertEquals("Ollama returned HTTP status 500", exception.getMessage());
        assertFalse(exception.getMessage().contains("private response detail"));
        server.verify();
    }

    @Test
    void preservesTimeoutCauseAndSanitizesItsMessage() {
        ClientHttpRequestFactory requestFactory = (uri, method) -> {
            throw new HttpTimeoutException("private timeout detail");
        };
        RestClient restClient = RestClient.builder()
                .baseUrl(BASE_URL)
                .requestFactory(requestFactory)
                .build();
        OllamaEmbeddingClient client = new OllamaEmbeddingClient(restClient, properties());

        OllamaClientException exception = assertThrows(
                OllamaClientException.class,
                () -> client.embed(List.of("text")));

        assertEquals("Ollama request timed out", exception.getMessage());
        assertNotNull(exception.getCause());
        assertTrue(hasCause(exception.getCause(), HttpTimeoutException.class));
        assertFalse(exception.getMessage().contains("private timeout detail"));
    }

    private static OllamaProperties properties() {
        OllamaProperties properties = new OllamaProperties();
        properties.setBaseUrl(BASE_URL);
        return properties;
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> expectedType) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (expectedType.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
