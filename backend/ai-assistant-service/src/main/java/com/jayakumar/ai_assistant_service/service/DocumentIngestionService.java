package com.jayakumar.ai_assistant_service.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.jayakumar.ai_assistant_service.dto.DocumentIngestionResponse;
import com.jayakumar.ai_assistant_service.dto.LoadedDocument;
import com.jayakumar.ai_assistant_service.dto.QdrantDocumentChunk;
import com.jayakumar.ai_assistant_service.exception.DocumentIngestionException;
import com.jayakumar.ai_assistant_service.exception.OllamaClientException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentIngestionService {

    private static final int CHUNK_SIZE_CODE_POINTS = 1000;
    private static final int CHUNK_OVERLAP_CODE_POINTS = 100;
    private static final int MAX_CHUNKS_PER_DOCUMENT = 100;
    private static final int MAX_DOCUMENT_CODE_POINTS =
            (MAX_CHUNKS_PER_DOCUMENT - 1)
                            * (CHUNK_SIZE_CODE_POINTS - CHUNK_OVERLAP_CODE_POINTS)
                    + CHUNK_SIZE_CODE_POINTS;

    private final CustomerIdentityService customerIdentityService;
    private final DocumentLoaderService documentLoaderService;
    private final TextChunker textChunker =
            new TextChunker(CHUNK_SIZE_CODE_POINTS, CHUNK_OVERLAP_CODE_POINTS);
    private final EmbeddingService embeddingService;
    private final QdrantVectorStore qdrantVectorStore;

    public DocumentIngestionService(
            CustomerIdentityService customerIdentityService,
            DocumentLoaderService documentLoaderService,
            EmbeddingService embeddingService,
            QdrantVectorStore qdrantVectorStore) {
        this.customerIdentityService = customerIdentityService;
        this.documentLoaderService = documentLoaderService;
        this.embeddingService = embeddingService;
        this.qdrantVectorStore = qdrantVectorStore;
    }

    public DocumentIngestionResponse ingest(MultipartFile file) {
        return ingest(file, "current", "current");
    }

    DocumentIngestionResponse ingest(
            MultipartFile file,
            String versionStatus,
            String documentStatus) {
        long customerId = customerIdentityService.getAuthenticatedCustomerId();
        LoadedDocument document = loadDocument(file);
        if (document.content().codePointCount(0, document.content().length())
                > MAX_DOCUMENT_CODE_POINTS) {
            throw tooManyChunks();
        }

        List<String> chunks = textChunker.chunk(document.content());
        if (chunks.isEmpty()) {
            throw new DocumentIngestionException("Document contains no extractable text");
        }
        if (chunks.size() > MAX_CHUNKS_PER_DOCUMENT) {
            throw tooManyChunks();
        }

        qdrantVectorStore.ensureCollection();
        List<List<Double>> embeddings = embeddingService.embed(chunks);
        if (embeddings == null || embeddings.size() != chunks.size()) {
            throw new OllamaClientException("Ollama returned an invalid embedding response");
        }

        UUID documentId = UUID.randomUUID();
        List<QdrantDocumentChunk> points = new ArrayList<>(chunks.size());
        for (int index = 0; index < chunks.size(); index++) {
            points.add(new QdrantDocumentChunk(
                    UUID.randomUUID(),
                    documentId,
                    embeddings.get(index),
                    document.fileName(),
                    document.contentType(),
                    index,
                    chunks.get(index),
                    versionStatus,
                    documentStatus));
        }

        qdrantVectorStore.upsertDocumentChunks(points, customerId);
        return new DocumentIngestionResponse(
                documentId,
                document.fileName(),
                document.contentType(),
                chunks.size());
    }

    private LoadedDocument loadDocument(MultipartFile file) {
        try {
            return documentLoaderService.loadDocument(file);
        } catch (IllegalArgumentException exception) {
            throw new DocumentIngestionException("Invalid document", exception);
        } catch (IOException exception) {
            throw new DocumentIngestionException(
                    "Document could not be read",
                    exception);
        }
    }

    private static DocumentIngestionException tooManyChunks() {
        return new DocumentIngestionException(
                "Document exceeds the maximum of "
                        + MAX_CHUNKS_PER_DOCUMENT
                        + " text chunks");
    }
}
