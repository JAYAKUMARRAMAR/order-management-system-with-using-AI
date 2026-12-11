package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.jayakumar.ai_assistant_service.config.QdrantProperties;
import com.jayakumar.ai_assistant_service.config.RagProperties;
import com.jayakumar.ai_assistant_service.dto.QdrantSearchResult;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RagRetrievalServiceTest {

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private QdrantVectorStore qdrantVectorStore;

    private RagProperties ragProperties;
    private RagRetrievalService retrievalService;

    @BeforeEach
    void setUp() {
        QdrantProperties qdrantProperties = new QdrantProperties();
        qdrantProperties.setVectorSize(3);
        ragProperties = new RagProperties();
        ragProperties.setTopK(3);
        ragProperties.setMinScore(0.5);
        ragProperties.setMaxContextCharacters(1000);
        retrievalService = new RagRetrievalService(
                embeddingService,
                qdrantVectorStore,
                qdrantProperties,
                ragProperties);
        lenient().when(embeddingService.embed(List.of("query")))
                .thenReturn(List.of(List.of(0.1, 0.2, 0.3)));
    }

    @Test
    void searchesWithAuthenticatedCustomerAndReturnsOnlyRelevantResults() {
        when(qdrantVectorStore.search(List.of(0.1, 0.2, 0.3), 42L, 3, true))
                .thenReturn(List.of(
                        result(0.91, "guide.txt", 0, "Relevant chunk"),
                        result(0.49, "weak.txt", 0, "Below threshold")));

        List<RetrievedChunk> chunks = retrievalService.retrieve("query", 42L);

        assertEquals(
                List.of(new RetrievedChunk(
                        "[S1]",
                        "document-1",
                        "guide.txt",
                        0,
                        "Relevant chunk",
                        0.91)),
                chunks);
        verify(qdrantVectorStore).ensureCollection();
        verify(qdrantVectorStore).search(List.of(0.1, 0.2, 0.3), 42L, 3, true);
    }

    @Test
    void stopsAddingChunksAtConfiguredContextLimit() {
        ragProperties.setMaxContextCharacters(10);
        when(qdrantVectorStore.search(List.of(0.1, 0.2, 0.3), 42L, 3, true))
                .thenReturn(List.of(
                        result(0.91, "first.txt", 0, "123456"),
                        result(0.90, "second.txt", 1, "78901"),
                        result(0.89, "third.txt", 2, "x")));

        List<RetrievedChunk> chunks = retrievalService.retrieve("query", 42L);

        assertEquals(1, chunks.size());
        assertEquals("[S1]", chunks.get(0).citationId());
        assertEquals("123456", chunks.get(0).text());
    }

    @Test
    void returnsEmptyContextForNoSearchResults() {
        when(qdrantVectorStore.search(List.of(0.1, 0.2, 0.3), 42L, 3, true))
                .thenReturn(List.of());

        assertEquals(List.of(), retrievalService.retrieve("query", 42L));
    }

    @Test
    void rejectsInvalidEmbeddingWithoutSearching() {
        when(embeddingService.embed(List.of("query"))).thenReturn(List.of(List.of(0.1)));

        assertThrows(
                OllamaClientException.class,
                () -> retrievalService.retrieve("query", 42L));

        verify(qdrantVectorStore, never()).search(anyList(), eq(42L), eq(3), eq(true));
    }

    @Test
    void rejectsNonpositiveCustomerIdentityBeforeCallingDependencies() {
        assertThrows(
                IllegalArgumentException.class,
                () -> retrievalService.retrieve("query", 0L));

        verify(qdrantVectorStore, never()).ensureCollection();
        verify(embeddingService, never()).embed(anyList());
    }

    @Test
    void diagnosticConflictModeIncludesArchivedDocuments() {
        when(qdrantVectorStore.search(
                List.of(0.1, 0.2, 0.3),
                42L,
                3,
                false)).thenReturn(List.of(
                        result(0.91, "current.txt", 0, "30 days"),
                        result(0.89, "archived.txt", 0, "14-day")));

        List<RetrievedChunk> chunks = retrievalService.retrieve(
                "query",
                42L,
                RagRetrievalService.RetrievalMode.DIAGNOSTIC_CONFLICT);

        assertEquals(2, chunks.size());
        verify(qdrantVectorStore).search(
                List.of(0.1, 0.2, 0.3),
                42L,
                3,
                false);
    }

    private static QdrantSearchResult result(
            double score,
            String fileName,
            int chunkIndex,
            String text) {
        return new QdrantSearchResult(
                "point-" + fileName,
                score,
                "document-1",
                fileName,
                "text/plain",
                chunkIndex,
                text);
    }
}
