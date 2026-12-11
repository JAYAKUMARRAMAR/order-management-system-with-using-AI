package com.jayakumar.ai_assistant_service.service;

import java.util.ArrayList;
import java.util.List;

import com.jayakumar.ai_assistant_service.config.QdrantProperties;
import com.jayakumar.ai_assistant_service.config.RagProperties;
import com.jayakumar.ai_assistant_service.dto.QdrantSearchResult;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class RagRetrievalService {
    public enum RetrievalMode {
        CURRENT_ONLY,
        DIAGNOSTIC_CONFLICT
    }

    private final EmbeddingService embeddingService;
    private final QdrantVectorStore qdrantVectorStore;
    private final QdrantProperties qdrantProperties;
    private final RagProperties ragProperties;

    public RagRetrievalService(
            EmbeddingService embeddingService,
            QdrantVectorStore qdrantVectorStore,
            QdrantProperties qdrantProperties,
            RagProperties ragProperties) {
        this.embeddingService = embeddingService;
        this.qdrantVectorStore = qdrantVectorStore;
        this.qdrantProperties = qdrantProperties;
        this.ragProperties = ragProperties;
    }

    public List<RetrievedChunk> retrieve(String input, long customerId) {
        return retrieve(input, customerId, RetrievalMode.CURRENT_ONLY);
    }

    public List<RetrievedChunk> retrieve(
            String input,
            long customerId,
            RetrievalMode retrievalMode) {
        if (!StringUtils.hasText(input)) {
            throw new IllegalArgumentException("Retrieval input is required");
        }
        if (customerId <= 0) {
            throw new IllegalArgumentException("A positive customer ID is required");
        }
        if (retrievalMode == null) {
            throw new IllegalArgumentException("Retrieval mode is required");
        }

        qdrantVectorStore.ensureCollection();
        List<List<Double>> embeddings = embeddingService.embed(List.of(input));
        if (embeddings == null
                || embeddings.size() != 1
                || !isValidVector(embeddings.get(0))) {
            throw new OllamaClientException("Ollama returned an invalid embedding response");
        }

        List<QdrantSearchResult> matches = qdrantVectorStore.search(
                embeddings.get(0),
                customerId,
                ragProperties.getTopK(),
                retrievalMode == RetrievalMode.CURRENT_ONLY);
        List<RetrievedChunk> retrievedChunks = new ArrayList<>();
        int contextCharacters = 0;
        for (QdrantSearchResult match : matches) {
            if (match.score() < ragProperties.getMinScore()) {
                continue;
            }
            if (contextCharacters + match.text().length()
                    > ragProperties.getMaxContextCharacters()) {
                break;
            }
            contextCharacters += match.text().length();
            retrievedChunks.add(new RetrievedChunk(
                    "[S" + (retrievedChunks.size() + 1) + "]",
                    match.documentId(),
                    match.fileName(),
                    match.chunkIndex(),
                    match.text(),
                    match.score()));
        }
        return List.copyOf(retrievedChunks);
    }

    private boolean isValidVector(List<Double> vector) {
        return vector != null
                && vector.size() == qdrantProperties.getVectorSize()
                && vector.stream().allMatch(value -> value != null && Double.isFinite(value));
    }
}
