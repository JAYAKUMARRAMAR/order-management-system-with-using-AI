package com.jayakumar.ai_assistant_service.client;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;

import com.jayakumar.ai_assistant_service.config.OllamaProperties;
import com.jayakumar.ai_assistant_service.dto.OllamaEmbeddingRequest;
import com.jayakumar.ai_assistant_service.dto.OllamaEmbeddingResponse;
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import com.jayakumar.ai_assistant_service.service.EmbeddingService;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class OllamaEmbeddingClient implements EmbeddingService {

    private final RestClient restClient;
    private final OllamaProperties properties;

    public OllamaEmbeddingClient(RestClient ollamaRestClient, OllamaProperties properties) {
        this.restClient = ollamaRestClient;
        this.properties = properties;
    }

    @Override
    public List<List<Double>> embed(List<String> inputs) {
        validateInputs(inputs);

        try {
            OllamaEmbeddingResponse response = restClient.post()
                    .uri("/api/embed")
                    .body(new OllamaEmbeddingRequest(
                            properties.getEmbeddingModel(),
                            List.copyOf(inputs)))
                    .retrieve()
                    .body(OllamaEmbeddingResponse.class);

            if (!isValidResponse(response, inputs.size())) {
                throw new OllamaClientException("Ollama returned an invalid embedding response");
            }
            return response.embeddings();
        } catch (RestClientResponseException exception) {
            throw new OllamaClientException(
                    "Ollama returned HTTP status " + exception.getStatusCode().value());
        } catch (ResourceAccessException exception) {
            if (isTimeout(exception)) {
                throw new OllamaClientException("Ollama request timed out", exception);
            }
            throw new OllamaClientException("Ollama server is unavailable", exception);
        } catch (RestClientException exception) {
            throw new OllamaClientException("Ollama returned an invalid embedding response");
        }
    }

    private static void validateInputs(List<String> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("At least one embedding input is required");
        }
        if (inputs.stream().anyMatch(input -> !StringUtils.hasText(input))) {
            throw new IllegalArgumentException("Each embedding input must contain text");
        }
    }

    private static boolean isValidResponse(
            OllamaEmbeddingResponse response,
            int expectedCount) {
        if (response == null
                || !StringUtils.hasText(response.model())
                || response.embeddings() == null
                || response.embeddings().size() != expectedCount
                || response.embeddings().isEmpty()) {
            return false;
        }

        List<List<Double>> embeddings = response.embeddings();
        int dimensions = embeddings.get(0) == null ? 0 : embeddings.get(0).size();
        return dimensions > 0
                && embeddings.stream().allMatch(vector ->
                        vector != null
                                && vector.size() == dimensions
                                && vector.stream().allMatch(value ->
                                        value != null && Double.isFinite(value)));
    }

    private static boolean isTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException
                    || cause instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
