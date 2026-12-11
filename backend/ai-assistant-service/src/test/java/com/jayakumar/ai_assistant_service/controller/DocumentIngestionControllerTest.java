package com.jayakumar.ai_assistant_service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayakumar.ai_assistant_service.dto.DocumentIngestionResponse;
import com.jayakumar.ai_assistant_service.service.DocumentIngestionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.multipart.MultipartFile;

@WebMvcTest(controllers = DocumentIngestionController.class)
@AutoConfigureMockMvc(addFilters = false)
class DocumentIngestionControllerTest {

    private static final String DOCUMENTS_URL = "/api/ai/documents";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DocumentIngestionService documentIngestionService;

    @Test
    void acceptsMultipartFileAndReturnsCreatedResponse() throws Exception {
        when(documentIngestionService.ingest(any(MultipartFile.class)))
                .thenReturn(new DocumentIngestionResponse(
                        UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8"),
                        "guide.txt",
                        "text/plain",
                        2));
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "guide.txt",
                "text/plain",
                "document content".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        mockMvc.perform(multipart(DOCUMENTS_URL)
                        .file(file)
                        .param("customerId", "999"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.documentId")
                        .value("6ba7b810-9dad-11d1-80b4-00c04fd430c8"))
                .andExpect(jsonPath("$.fileName").value("guide.txt"))
                .andExpect(jsonPath("$.chunkCount").value(2));

        verify(documentIngestionService).ingest(any(MultipartFile.class));
    }
}
