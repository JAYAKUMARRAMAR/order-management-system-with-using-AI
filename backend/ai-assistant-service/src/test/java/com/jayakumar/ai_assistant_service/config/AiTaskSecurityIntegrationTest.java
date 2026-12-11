package com.jayakumar.ai_assistant_service.config;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.jayakumar.ai_assistant_service.dto.AiTaskRequest;
import com.jayakumar.ai_assistant_service.dto.AiTaskResponse;
import com.jayakumar.ai_assistant_service.service.AiTaskService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AiTaskSecurityIntegrationTest {

    private static final String TEST_SECRET =
            "ai-assistant-test-signing-key-only-not-for-deployment-2026";
    private static final String TASK_REQUEST = """
            {
              "role": "summarizer",
              "instructions": "Summarize briefly",
              "input": "Test input",
              "outputFormat": "text"
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AiTaskService aiTaskService;

    @Test
    void rejectsRequestsWithoutBearerToken() throws Exception {
        mockMvc.perform(post("/api/ai/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(TASK_REQUEST))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsDocumentIngestionWithoutBearerToken() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "notes.txt",
                "text/plain",
                "document text".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/ai/documents").file(file))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsDocumentIngestionTokenWithoutCustomerIdClaim() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "notes.txt",
                "text/plain",
                "document text".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/ai/documents")
                        .file(file)
                        .header("Authorization", "Bearer " + createToken(TEST_SECRET)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsTokenSignedWithAnotherKey() throws Exception {
        String invalidToken = createToken("unrelated-test-key-with-more-than-32-bytes");

        mockMvc.perform(post("/api/ai/tasks")
                        .header("Authorization", "Bearer " + invalidToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(TASK_REQUEST))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void acceptsValidAuthServiceStyleHs256BearerTokenWithoutCsrfToken() throws Exception {
        when(aiTaskService.executeTask(any(AiTaskRequest.class)))
                .thenReturn(new AiTaskResponse("Summary", "qwen3:1.7b", "text"));

        mockMvc.perform(post("/api/ai/tasks")
                        .header("Authorization", "Bearer " + createToken(TEST_SECRET))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(TASK_REQUEST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("Summary"))
                .andExpect(jsonPath("$.outputFormat").value("text"));

        verify(aiTaskService).executeTask(any(AiTaskRequest.class));
    }

    private static String createToken(String secret) throws Exception {
        long issuedAt = System.currentTimeMillis() / 1000;
        String header = encode("{\"alg\":\"HS256\",\"typ\":\"JWT\"}");
        String payload = encode(
                "{\"sub\":\"local-test\",\"iat\":" + issuedAt
                        + ",\"exp\":" + (issuedAt + 300) + "}");
        String signingInput = header + "." + payload;

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
        return signingInput + "." + signature;
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
