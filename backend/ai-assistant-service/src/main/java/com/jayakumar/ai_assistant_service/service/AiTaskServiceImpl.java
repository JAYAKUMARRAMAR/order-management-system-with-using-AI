package com.jayakumar.ai_assistant_service.service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.jayakumar.ai_assistant_service.client.OllamaClient;
import com.jayakumar.ai_assistant_service.config.OllamaProperties;
import com.jayakumar.ai_assistant_service.dto.AiTaskRequest;
import com.jayakumar.ai_assistant_service.dto.AiTaskResponse;
import com.jayakumar.ai_assistant_service.dto.OllamaChatResponse;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class AiTaskServiceImpl implements AiTaskService {

    private static final Set<String> SUPPORTED_OUTPUT_FORMATS =
            Set.of("text", "markdown", "json");

    private final Validator validator;
    private final PromptBuilder promptBuilder;
    private final OllamaClient ollamaClient;
    private final OllamaProperties ollamaProperties;
    private final ObjectMapper objectMapper;
    private final CustomerIdentityService customerIdentityService;
    private final RagRetrievalService ragRetrievalService;

    public AiTaskServiceImpl(
            Validator validator,
            PromptBuilder promptBuilder,
            OllamaClient ollamaClient,
            OllamaProperties ollamaProperties,
            ObjectMapper objectMapper,
            CustomerIdentityService customerIdentityService,
            RagRetrievalService ragRetrievalService) {
        this.validator = validator;
        this.promptBuilder = promptBuilder;
        this.ollamaClient = ollamaClient;
        this.ollamaProperties = ollamaProperties;
        this.objectMapper = objectMapper;
        this.customerIdentityService = customerIdentityService;
        this.ragRetrievalService = ragRetrievalService;
    }

    @Override
    public AiTaskResponse executeTask(AiTaskRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Task request is required");
        }
        validateRequest(request);
        if (!SUPPORTED_OUTPUT_FORMATS.contains(request.outputFormat())) {
            throw new IllegalArgumentException("Unsupported output format");
        }

        long customerId = customerIdentityService.getAuthenticatedCustomerId();
        List<RetrievedChunk> retrievedChunks =
                ragRetrievalService.retrieve(request.input(), customerId);
        BuiltAiPrompt prompt = promptBuilder.buildPrompt(request, retrievedChunks);
        OllamaChatResponse chatResponse = ollamaClient.chat(prompt.messages());
        if (chatResponse == null
                || chatResponse.message() == null
                || !StringUtils.hasText(chatResponse.message().content())) {
            throw new IllegalStateException("Ollama returned an empty response");
        }

        String result = chatResponse.message().content();
        if ("json".equals(request.outputFormat())) {
            validateJson(result);
        } else if (!prompt.sources().isEmpty()) {
            result = appendSources(result, prompt.sources());
        }

        return new AiTaskResponse(
                result,
                ollamaProperties.getModel(),
                request.outputFormat());
    }

    private void validateRequest(AiTaskRequest request) {
        Set<ConstraintViolation<?>> violations = new HashSet<>(validator.validate(request));
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
    }

    private void validateJson(String result) {
        try {
            objectMapper.readTree(result);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "Ollama returned invalid JSON for the requested output format",
                    exception);
        }
    }

    private static String appendSources(String result, List<RetrievedChunk> sources) {
        StringBuilder citations = new StringBuilder(result.stripTrailing())
                .append("\n\nSources:\n");
        for (RetrievedChunk source : sources) {
            citations.append("- ")
                    .append(source.citationId())
                    .append(' ')
                    .append(safeFileName(source.fileName()))
                    .append(" (chunk ")
                    .append(source.chunkIndex() + 1)
                    .append(")\n");
        }
        return citations.toString().stripTrailing();
    }

    private static String safeFileName(String fileName) {
        String safeName = fileName.replaceAll("[\\p{Cntrl}\\[\\]]", "_");
        int codePointCount = safeName.codePointCount(0, safeName.length());
        if (codePointCount > 160) {
            safeName = safeName.substring(0, safeName.offsetByCodePoints(0, 160));
        }
        return safeName;
    }
}
