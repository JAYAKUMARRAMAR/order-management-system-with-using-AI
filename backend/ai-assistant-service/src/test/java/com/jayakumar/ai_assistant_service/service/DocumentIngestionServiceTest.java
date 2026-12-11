package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.jayakumar.ai_assistant_service.dto.QdrantDocumentChunk;
import com.jayakumar.ai_assistant_service.exception.DocumentIngestionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

@ExtendWith(MockitoExtension.class)
class DocumentIngestionServiceTest {

    @Mock
    private CustomerIdentityService customerIdentityService;

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private QdrantVectorStore qdrantVectorStore;

    private DocumentIngestionService documentIngestionService;

    @BeforeEach
    void setUp() {
        documentIngestionService = new DocumentIngestionService(
                customerIdentityService,
                new DocumentLoaderService(),
                embeddingService,
                qdrantVectorStore);
        when(customerIdentityService.getAuthenticatedCustomerId()).thenReturn(42L);
    }

    @Test
    void loadsChunksEmbedsAndPersistsUnderAuthenticatedCustomer() {
        MockMultipartFile file = textFile("guide.txt", "abcdefghij");
        when(embeddingService.embed(List.of("abcdefghij")))
                .thenReturn(List.of(List.of(0.1, 0.2, 0.3)));

        var response = documentIngestionService.ingest(file);

        assertEquals("guide.txt", response.fileName());
        assertEquals("text/plain", response.contentType());
        assertEquals(1, response.chunkCount());
        ArgumentCaptor<List<QdrantDocumentChunk>> chunksCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(qdrantVectorStore).upsertDocumentChunks(
                chunksCaptor.capture(),
                org.mockito.ArgumentMatchers.eq(42L));
        verify(qdrantVectorStore).ensureCollection();
        QdrantDocumentChunk chunk = chunksCaptor.getValue().get(0);
        assertEquals(response.documentId(), chunk.documentId());
        assertEquals("abcdefghij", chunk.text());
        assertEquals(0, chunk.chunkIndex());
        assertEquals("guide.txt", chunk.fileName());
        verify(customerIdentityService).getAuthenticatedCustomerId();
    }

    @Test
    void splitsUsingApprovedChunkSizeAndOverlap() {
        String text = "a".repeat(1001);
        MockMultipartFile file = textFile("long.txt", text);
        when(embeddingService.embed(anyList()))
                .thenReturn(List.of(List.of(0.1), List.of(0.2)));

        var response = documentIngestionService.ingest(file);

        assertEquals(2, response.chunkCount());
        ArgumentCaptor<List<String>> embeddedChunks = ArgumentCaptor.forClass(List.class);
        verify(embeddingService).embed(embeddedChunks.capture());
        assertEquals(List.of(1000, 101), embeddedChunks.getValue().stream()
                .map(String::length)
                .toList());
        verify(qdrantVectorStore).upsertDocumentChunks(
                org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.eq(42L));
        verify(qdrantVectorStore).ensureCollection();
    }

    @Test
    void rejectsUnsupportedFilesBeforeCallingEmbeddingOrQdrant() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "guide.docx",
                "application/octet-stream",
                "not supported".getBytes(StandardCharsets.UTF_8));

        assertThrows(DocumentIngestionException.class,
                () -> documentIngestionService.ingest(file));

        verifyNoInteractions(embeddingService, qdrantVectorStore);
    }

    @Test
    void rejectsDocumentsOverChunkLimitBeforeCallingEmbeddingOrQdrant() {
        MockMultipartFile file = textFile("too-many-chunks.txt", "x".repeat(90_101));

        assertThrows(DocumentIngestionException.class,
                () -> documentIngestionService.ingest(file));

        verify(embeddingService, never()).embed(anyList());
        verifyNoInteractions(qdrantVectorStore);
    }

    @Test
    void acceptsDocumentAtMaximumChunkLimit() {
        MockMultipartFile file = textFile("maximum.txt", "x".repeat(90_100));
        when(embeddingService.embed(anyList()))
                .thenReturn(java.util.Collections.nCopies(100, List.of(0.1)));

        var response = documentIngestionService.ingest(file);

        assertEquals(100, response.chunkCount());
        verify(qdrantVectorStore).upsertDocumentChunks(
                org.mockito.ArgumentMatchers.argThat(chunks -> chunks.size() == 100),
                org.mockito.ArgumentMatchers.eq(42L));
        verify(qdrantVectorStore).ensureCollection();
    }

    @Test
    void rejectsEmbeddingCountMismatchWithoutWritingVectors() {
        when(embeddingService.embed(List.of("content")))
                .thenReturn(List.of());

        assertThrows(
                com.jayakumar.ai_assistant_service.exception.OllamaClientException.class,
                () -> documentIngestionService.ingest(textFile("notes.txt", "content")));

        verify(qdrantVectorStore).ensureCollection();
        verify(qdrantVectorStore, never()).upsertDocumentChunks(anyList(),
                org.mockito.ArgumentMatchers.anyLong());
    }

    private static MockMultipartFile textFile(String fileName, String text) {
        return new MockMultipartFile(
                "file",
                fileName,
                "text/plain",
                text.getBytes(StandardCharsets.UTF_8));
    }
}
