package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.jayakumar.ai_assistant_service.client.OllamaClient;
import com.jayakumar.ai_assistant_service.config.OllamaProperties;
import com.jayakumar.ai_assistant_service.dto.AiTaskRequest;
import com.jayakumar.ai_assistant_service.dto.AiTaskResponse;
import com.jayakumar.ai_assistant_service.dto.OllamaChatResponse;
import com.jayakumar.ai_assistant_service.dto.OllamaMessage;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class AiTaskServiceImplTest {

    private static final String MODEL = "qwen3:1.7b";

    @Mock
    private OllamaClient ollamaClient;

    @Mock
    private CustomerIdentityService customerIdentityService;

    @Mock
    private RagRetrievalService ragRetrievalService;

    private ValidatorFactory validatorFactory;
    private OllamaProperties properties;
    private AiTaskServiceImpl aiTaskService;

    @BeforeEach
    void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        Validator validator = validatorFactory.getValidator();
        properties = new OllamaProperties();
        properties.setModel(MODEL);
        properties.setMaxPromptLength(12000);
        PromptBuilder promptBuilder = new PromptBuilder(properties);
        ObjectMapper objectMapper = JsonMapper.builder().build();
        lenient().when(customerIdentityService.getAuthenticatedCustomerId()).thenReturn(42L);
        lenient().when(ragRetrievalService.retrieve(anyString(), anyLong())).thenReturn(List.of());
        aiTaskService = new AiTaskServiceImpl(
                validator,
                promptBuilder,
                ollamaClient,
                properties,
                objectMapper,
                customerIdentityService,
                ragRetrievalService);
    }

    @AfterEach
    void closeValidatorFactory() {
        validatorFactory.close();
    }

    @Test
    void validatesRequiredFieldsAtTheServiceBoundary() {
        AiTaskRequest request = new AiTaskRequest(null, "instructions", null, "input", "text");

        assertThrows(ConstraintViolationException.class, () -> aiTaskService.executeTask(request));
        verify(ollamaClient, never()).chat(anyList());
    }

    @Test
    void rejectsUnsupportedOutputFormatBeforeCallingOllama() {
        AiTaskRequest request = request("xml");

        assertThrows(IllegalArgumentException.class, () -> aiTaskService.executeTask(request));
        verify(ollamaClient, never()).chat(anyList());
    }

    @Test
    void rejectsCombinedPromptLengthBeforeCallingOllama() {
        properties.setMaxPromptLength(1);

        assertThrows(
                IllegalArgumentException.class,
                () -> aiTaskService.executeTask(request("text")));
        verify(ollamaClient, never()).chat(anyList());
    }

    @Test
    void returnsActualOllamaContentAndConfiguredModel() {
        when(ollamaClient.chat(anyList())).thenReturn(response("Actual model output"));

        AiTaskResponse result = aiTaskService.executeTask(request("markdown"));

        assertEquals("Actual model output", result.result());
        assertEquals(MODEL, result.model());
        assertEquals("markdown", result.outputFormat());
    }

    @Test
    void rejectsEmptyOllamaResponse() {
        when(ollamaClient.chat(anyList())).thenReturn(response("  "));

        assertThrows(
                IllegalStateException.class,
                () -> aiTaskService.executeTask(request("text")));
    }

    @Test
    void propagatesSanitizedOllamaClientFailure() {
        OllamaClientException failure =
                new OllamaClientException("Ollama server is unavailable");
        when(ollamaClient.chat(anyList())).thenThrow(failure);

        OllamaClientException thrown = assertThrows(
                OllamaClientException.class,
                () -> aiTaskService.executeTask(request("text")));

        assertEquals("Ollama server is unavailable", thrown.getMessage());
    }

    @Test
    void acceptsSyntacticallyValidJsonOutput() {
        String json = """
                {"summary":"Actual model output"}
                """.trim();
        when(ollamaClient.chat(anyList())).thenReturn(response(json));

        AiTaskResponse result = aiTaskService.executeTask(request("json"));

        assertEquals(json, result.result());
        assertEquals(MODEL, result.model());
    }

    @Test
    void rejectsSyntacticallyInvalidJsonWithoutReplacingIt() {
        String invalidJson = "{not valid json";
        when(ollamaClient.chat(anyList())).thenReturn(response(invalidJson));

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> aiTaskService.executeTask(request("json")));

        assertEquals(
                "Ollama returned invalid JSON for the requested output format",
                thrown.getMessage());
    }

    @Test
    void passesBuiltSystemAndUserMessagesToExistingClient() {
        when(ollamaClient.chat(anyList())).thenReturn(response("Done"));
        AiTaskRequest request = new AiTaskRequest(
                "assistant",
                "Summarize",
                "Be concise",
                "Source material",
                "text");

        aiTaskService.executeTask(request);

        verify(ollamaClient).chat(argThat(messages -> {
            assertEquals(
                    List.of("system", "user"),
                    messages.stream().map(OllamaMessage::role).toList());
            assertTrue(messages.get(0).content().contains("Be concise"));
            assertTrue(messages.get(1).content().contains("Source material"));
            return true;
        }));
    }

    @Test
    void retrievesCustomerScopedContextAndReturnsDeterministicSourceCitation() {
        when(ragRetrievalService.retrieve("Source material", 42L)).thenReturn(List.of(
                new RetrievedChunk(
                        "[S1]",
                        "document-1",
                        "guide.txt",
                        0,
                        "Relevant evidence",
                        0.91)));
        when(ollamaClient.chat(anyList())).thenReturn(response("Answer [S1]"));

        AiTaskResponse result = aiTaskService.executeTask(request("markdown"));

        assertEquals(
                "Answer [S1]\n\nSources:\n- [S1] guide.txt (chunk 1)",
                result.result());
        verify(customerIdentityService).getAuthenticatedCustomerId();
        verify(ragRetrievalService).retrieve("Source material", 42L);
        verify(ollamaClient).chat(argThat(messages ->
                messages.get(1).content().contains("Relevant evidence")
                        && messages.get(1).content().contains("[S1]")));
    }

    @Test
    void keepsJsonOutputValidWithoutAppendingNonJsonCitations() {
        when(ragRetrievalService.retrieve("Source material", 42L)).thenReturn(List.of(
                new RetrievedChunk(
                        "[S1]",
                        "document-1",
                        "guide.txt",
                        0,
                        "Relevant evidence",
                        0.91)));
        String json = "{\"answer\":\"Found in [S1]\"}";
        when(ollamaClient.chat(anyList())).thenReturn(response(json));

        AiTaskResponse result = aiTaskService.executeTask(request("json"));

        assertEquals(json, result.result());
    }

    private static AiTaskRequest request(String outputFormat) {
        return new AiTaskRequest(
                "assistant",
                "Summarize the input",
                null,
                "Source material",
                outputFormat);
    }

    private static OllamaChatResponse response(String content) {
        return new OllamaChatResponse(
                MODEL,
                new OllamaMessage("assistant", content),
                true);
    }
}
