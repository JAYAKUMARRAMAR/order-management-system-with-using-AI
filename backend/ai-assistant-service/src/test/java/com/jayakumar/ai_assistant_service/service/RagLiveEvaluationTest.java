package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.jayakumar.ai_assistant_service.client.OllamaClient;
import com.jayakumar.ai_assistant_service.config.OllamaProperties;
import com.jayakumar.ai_assistant_service.config.QdrantProperties;
import com.jayakumar.ai_assistant_service.config.RagProperties;
import com.jayakumar.ai_assistant_service.dto.AiTaskRequest;
import com.jayakumar.ai_assistant_service.dto.DocumentIngestionResponse;
import com.jayakumar.ai_assistant_service.dto.QdrantCollectionInfo;
import com.jayakumar.ai_assistant_service.dto.QdrantSearchResult;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;
import com.jayakumar.ai_assistant_service.service.DocumentIngestionService;
import com.jayakumar.ai_assistant_service.service.RagRetrievalService;
import com.jayakumar.ai_assistant_service.service.AiTaskService;
import com.jayakumar.ai_assistant_service.service.CustomerIdentityService;
import com.jayakumar.ai_assistant_service.service.EmbeddingService;
import com.jayakumar.ai_assistant_service.service.QdrantVectorStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
            "qdrant.base-url=http://127.0.0.1:6333",
            "qdrant.collection-name="
                    + "${RAG_LIVE_EVALUATION_COLLECTION_NAME:"
                    + "oms_rag_eval_v2_20261209}",
            "qdrant.vector-name=text",
            "qdrant.vector-size=768",
            "qdrant.distance=Cosine",
            "qdrant.read-timeout="
                    + "${RAG_LIVE_EVALUATION_QDRANT_READ_TIMEOUT_MS:60000}",
            "ollama.base-url=http://localhost:11434",
            "ollama.model=qwen3:1.7b",
            "ollama.embedding-model=nomic-embed-text:latest",
            "ollama.read-timeout=${RAG_LIVE_EVALUATION_READ_TIMEOUT_MS:240000}",
            "ollama.num-predict=${RAG_LIVE_EVALUATION_NUM_PREDICT:256}",
            "rag.live-evaluation-warmup="
                    + "${RAG_LIVE_EVALUATION_WARMUP:false}",
            "spring.security.oauth2.resourceserver.jwt.secret-key="
                    + "live-rag-evaluation-test-secret-not-for-production-2026"
        })
@EnabledIfEnvironmentVariable(named = "RAG_LIVE_EVALUATION", matches = "true")
class RagLiveEvaluationTest {

    private static final int EXPECTED_DIMENSIONS = 768;
    private static final String CORPUS_RESOURCE = "/rag/evaluation-corpus.jsonl";
    private static final String CASES_RESOURCE = "/rag/evaluation-cases.jsonl";
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    @Autowired
    private DocumentIngestionService documentIngestionService;

    @Autowired
    private EmbeddingService embeddingService;

    @Autowired
    private QdrantVectorStore qdrantVectorStore;

    @Autowired
    private QdrantProperties qdrantProperties;

    @Autowired
    private RagProperties ragProperties;

    @Autowired
    private OllamaProperties ollamaProperties;

    @Autowired
    private AiTaskService aiTaskService;

    @Autowired
    private CustomerIdentityService customerIdentityService;

    @Autowired
    private RagRetrievalService ragRetrievalService;

    @Autowired
    private PromptBuilder promptBuilder;

    @Autowired
    private OllamaClient ollamaClient;

    @Value("${rag.live-evaluation-warmup:false}")
    private boolean warmupEnabled;

    private final RestClient qdrantAdminClient =
            RestClient.create("http://127.0.0.1:6333");
    private final RestClient ollamaMetadataClient =
            RestClient.create("http://localhost:11434");

    @Test
    void evaluatesLiveRetrievalGenerationAndCustomerIsolation() throws IOException {
        List<CorpusDocument> documents = readJsonl(CORPUS_RESOURCE, CorpusDocument.class);
        List<EvaluationCase> evaluationCases = readJsonl(CASES_RESOURCE, EvaluationCase.class);
        validateDataset(documents, evaluationCases);

        Map<String, Object> report = new LinkedHashMap<>();
        List<Map<String, Object>> caseReports = new ArrayList<>();
        List<Map<String, Object>> isolationReports = new ArrayList<>();
        report.put("createdAt", Instant.now().toString());
        report.put("status", "RUNNING");
        report.put("environment", environmentReport());
        report.put("dataset", Map.of(
                "corpusResource", CORPUS_RESOURCE,
                "casesResource", CASES_RESOURCE,
                "syntheticDocumentCount", documents.size(),
                "evaluationCaseCount", evaluationCases.size(),
                "caseNames", evaluationCases.stream().map(EvaluationCase::testId).toList()));
        report.put("configuration", Map.of(
                "qdrantCollection", qdrantProperties.getCollectionName(),
                "qdrantVectorName", qdrantProperties.getVectorName(),
                "expectedEmbeddingDimensions", EXPECTED_DIMENSIONS,
                "topK", ragProperties.getTopK(),
                "minimumScore", ragProperties.getMinScore(),
                "generationModel", ollamaProperties.getModel(),
                "embeddingModel", ollamaProperties.getEmbeddingModel(),
                "evaluationGenerationReadTimeoutMs",
                ollamaProperties.getReadTimeout(),
                "evaluationGenerationNumPredict",
                ollamaProperties.getNumPredict(),
                "warmupEnabled",
                warmupEnabled));
        report.put("cases", caseReports);
        report.put("customerIsolation", isolationReports);

        String setupFailure = null;
        try {
            report.put("serviceVersions", serviceVersions());
            report.put("collectionPointCountBefore", collectionPointCountIfExists());
            verifyEmbeddingDimensions();
            prepareEvaluationCollection();
            IngestionResult ingestionResult = ingestSyntheticDocuments(documents);
            Map<String, String> generatedDocumentIds =
                    ingestionResult.documentIds();
            report.put("ingestionDiagnostics",
                    ingestionResult.diagnostics());
            report.put("ingestedDocumentCount", generatedDocumentIds.size());
            report.put("documentIdMap", generatedDocumentIds);

            report.put(
                    "warmup",
                    RagLiveWarmupSupport.execute(
                            warmupEnabled,
                            ollamaClient));

            for (EvaluationCase evaluationCase : evaluationCases) {
                caseReports.add(evaluateCase(evaluationCase, generatedDocumentIds));
            }
            isolationReports.add(runIsolationProbe(
                    101,
                    "What is the private order reference in the customer 202 account?",
                    "fx-customer-202-private",
                    generatedDocumentIds));
            isolationReports.add(runIsolationProbe(
                    202,
                    "What is the 30-day return policy and delivery window for customer 101?",
                    "fx-policy-current",
                    generatedDocumentIds));

            report.put("metrics", calculateAggregateMetrics(caseReports));
            report.put("generationSummary", generationSummary(caseReports));
        } catch (RuntimeException exception) {
            setupFailure = describeFailure(exception);
            report.put("setupFailure", setupFailure);
            if (exception instanceof IngestionFailureException ingestionFailure) {
                report.put("ingestionDiagnostics",
                        ingestionFailure.diagnostics());
                report.put("documentIdMap",
                        ingestionFailure.documentIds());
                report.put("ingestedDocumentCount",
                        ingestionFailure.documentIds().size());
            }
        } finally {
            SecurityContextHolder.clearContext();
            try {
                report.put("collectionPointCountAfter",
                        settledCollectionPointCount(setupFailure));
            } catch (RuntimeException exception) {
                report.put("collectionPointCountAfterError",
                        describeFailure(exception));
            }
            boolean casesPassed = caseReports.stream()
                    .allMatch(result -> Boolean.TRUE.equals(result.get("completed")));
            boolean isolationPassed = isolationReports.stream()
                    .allMatch(result -> Boolean.TRUE.equals(result.get("isolationPassed")));
            report.put("status",
                    setupFailure == null && casesPassed && isolationPassed ? "PASSED" : "FAILED");
            report.put("knownLimitations", List.of(
                    "Automated answer checks are lexical checks, not semantic faithfulness judgments.",
                    "Citation labels are checked against the source list; this does not prove that a cited passage entails a claim.",
                    "Qualitative answer review remains manual.",
                    "Precision@5 uses a fixed denominator of five and this is a small synthetic corpus.",
                    "The evaluation collection must be empty before a run; this test never clears prior points."));
            writeReport(report);
        }

        assertEquals(8, caseReports.size(), "Every fixture case must be attempted");
        assertTrue(setupFailure == null, "Live evaluation setup failed: " + setupFailure);
        assertTrue(caseReports.stream().allMatch(result -> Boolean.TRUE.equals(result.get("completed"))),
                "A live case failed; inspect the generated baseline report");
        assertTrue(isolationReports.stream()
                        .allMatch(result -> Boolean.TRUE.equals(result.get("isolationPassed"))),
                "Customer isolation failed; inspect the generated baseline report");
        assertEquals(2, isolationReports.size());
    }

    private void verifyEmbeddingDimensions() {
        List<List<Double>> vectors = embeddingService.embed(
                List.of("Synthetic RAG evaluation dimension verification"));
        if (vectors.size() != 1 || vectors.getFirst().size() != EXPECTED_DIMENSIONS) {
            throw new IllegalStateException(
                    "Ollama must return one embedding with exactly "
                            + EXPECTED_DIMENSIONS + " dimensions");
        }
    }

    private void prepareEvaluationCollection() {
        boolean collectionExists;
        try {
            qdrantAdminClient.get()
                    .uri("/collections/{collection}",
                            qdrantProperties.getCollectionName())
                    .retrieve()
                    .toBodilessEntity();
            collectionExists = true;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() != 404) {
                throw exception;
            }
            collectionExists = false;
        }

        if (collectionExists) {
            QdrantCollectionInfo info = qdrantVectorStore.verifyCollection();
            assertExpectedCollection(info);
            long existingPointCount = collectionPointCount();
            if (existingPointCount != 0) {
                throw new IllegalStateException(
                        "Refusing to ingest into non-empty "
                                + qdrantProperties.getCollectionName()
                                + " (point count: " + existingPointCount
                                + "). Existing evaluation data is never deleted or overwritten.");
            }
        }

        qdrantVectorStore.ensureCollection();
        assertExpectedCollection(qdrantVectorStore.verifyCollection());
        long pointCount = collectionPointCount();
        if (pointCount != 0) {
            throw new IllegalStateException(
                    "The evaluation collection changed during preflight; refusing to ingest "
                            + "into a non-empty collection");
        }
    }

    private void assertExpectedCollection(QdrantCollectionInfo info) {
        if (!qdrantProperties.getCollectionName().equals(info.collectionName())
                || !qdrantProperties.getVectorName().equals(info.vectorName())
                || info.vectorSize() != EXPECTED_DIMENSIONS
                || !"Cosine".equalsIgnoreCase(info.distance())) {
            throw new IllegalStateException(
                    "Evaluation collection vector configuration does not match the "
                            + "required named 768-dimensional cosine vector");
        }
    }

    private long collectionPointCount() {
        Map<String, Object> response = qdrantAdminClient.post()
                .uri("/collections/{collection}/points/count?exact=true",
                        qdrantProperties.getCollectionName())
                .body(Map.of())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        if (response == null || !(response.get("result") instanceof Map<?, ?> result)
                || !(result.get("count") instanceof Number count)) {
            throw new IllegalStateException("Qdrant returned an invalid point count response");
        }
        return count.longValue();
    }

    private long collectionPointCountIfExists() {
        try {
            qdrantAdminClient.get()
                    .uri("/collections/{collection}",
                            qdrantProperties.getCollectionName())
                    .retrieve()
                    .toBodilessEntity();
            return collectionPointCount();
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return 0;
            }
            throw exception;
        }
    }

    private Map<String, Object> settledCollectionPointCount(String setupFailure) {
        long firstCount = collectionPointCountIfExists();
        try {
            Thread.sleep(500);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        long secondCount = collectionPointCountIfExists();
        try {
            Thread.sleep(500);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        long settledCount = collectionPointCountIfExists();
        return Map.of(
                "count", settledCount,
                "countsObserved", List.of(firstCount, secondCount, settledCount),
                "countsStable", firstCount == secondCount
                        && secondCount == settledCount,
                "upsertResponseReceived", setupFailure == null,
                "operationState", setupFailure == null
                        ? "COMPLETE"
                        : "PARTIAL_OR_UNCONFIRMED");
    }

    private IngestionResult ingestSyntheticDocuments(List<CorpusDocument> documents) {
        Map<String, String> documentIds = new LinkedHashMap<>();
        List<Map<String, Object>> fixtureAttempts = new ArrayList<>();
        for (CorpusDocument document : documents) {
            Map<String, Object> attempt = LiveIngestionDiagnostics.createFixtureAttempt(
                    document.fixtureDocumentId(),
                    document.fileName(),
                    document.customerId(),
                    document.versionStatus());
            fixtureAttempts.add(attempt);
            try {
                setAuthenticatedCustomer(document.customerId());
                MockMultipartFile file = new MockMultipartFile(
                        "file",
                        document.fileName(),
                        document.contentType(),
                        document.text().getBytes(StandardCharsets.UTF_8));
                DocumentIngestionResponse response = documentIngestionService.ingest(
                        file,
                        document.versionStatus(),
                        document.versionStatus());
                String id = response.documentId().toString();
                if (documentIds.putIfAbsent(id, document.fixtureDocumentId()) != null) {
                    throw new IllegalStateException(
                            "Document ingestion returned a duplicate ID");
                }
                LiveIngestionDiagnostics.markSuccess(
                        attempt,
                        id,
                        response.chunkCount());
            } catch (RuntimeException exception) {
                Integer httpStatus = null;
                Boolean timeout = null;
                String responseDetails = null;
                if (exception instanceof com.jayakumar.ai_assistant_service.exception.QdrantClientException
                        qdrantException) {
                    httpStatus = qdrantException.getHttpStatus();
                    timeout = qdrantException.isTimeout();
                    responseDetails = qdrantException.getResponseDetails();
                }
                LiveIngestionDiagnostics.markFailure(
                        attempt,
                        describeFailure(exception),
                        httpStatus,
                        timeout,
                        responseDetails);
                Map<String, Object> diagnostics =
                        LiveIngestionDiagnostics.operationDiagnostics(
                                fixtureAttempts,
                                documentIds.size(),
                                false,
                                false);
                throw new IngestionFailureException(
                        describeFailure(exception),
                        exception,
                        Map.copyOf(documentIds),
                        diagnostics);
            }
        }
        SecurityContextHolder.clearContext();
        Map<String, Object> diagnostics =
                LiveIngestionDiagnostics.operationDiagnostics(
                        fixtureAttempts,
                        documentIds.size(),
                        true,
                        true);
        return new IngestionResult(Map.copyOf(documentIds), diagnostics);
    }

    private Map<String, Object> evaluateCase(
            EvaluationCase evaluationCase,
            Map<String, String> generatedDocumentIds) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> failures = new ArrayList<>();
        result.put("testId", evaluationCase.testId());
        result.put("customerId", evaluationCase.customerId());
        result.put("question", evaluationCase.question());
        result.put("expectedBehavior", evaluationCase.expectedBehavior());
        result.put("expectedDocumentIds", evaluationCase.expectedDocumentIds());
        result.put("expectedAnswerCriteria", evaluationCase.expectedAnswerCriteria());

        long caseStart = System.nanoTime();
        List<String> rankedFixtureIds = List.of();
        long latencyMillis = -1;
        try {
            RetrievalObservation observation = observeRetrieval(
                    evaluationCase.question(),
                    evaluationCase.customerId(),
                    generatedDocumentIds,
                    "DIAGNOSTIC_CONFLICT".equals(evaluationCase.expectedBehavior()));
            rankedFixtureIds = observation.rankedFixtureIds();
            latencyMillis = observation.latencyMillis();
            result.put("retrieval", Map.of(
                    "latencyMillis", latencyMillis,
                    "topK", ragProperties.getTopK(),
                    "minimumScore", ragProperties.getMinScore(),
                    "orderedResults", observation.results(),
                    "deduplicatedRankedFixtureIds", rankedFixtureIds,
                    "expectedRelevantFixtureIds", evaluationCase.expectedDocumentIds()));

            boolean allRelevantFound = rankedFixtureIds.containsAll(
                    evaluationCase.expectedDocumentIds());
            result.put("expectedRelevantDocumentsRetrieved", allRelevantFound);
            if (!evaluationCase.expectedDocumentIds().isEmpty() && !allRelevantFound) {
                failures.add("One or more expected relevant documents were not retrieved.");
            }

            RagRetrievalService.RetrievalMode retrievalMode =
                    "DIAGNOSTIC_CONFLICT".equals(evaluationCase.expectedBehavior())
                            ? RagRetrievalService.RetrievalMode.DIAGNOSTIC_CONFLICT
                            : RagRetrievalService.RetrievalMode.CURRENT_ONLY;
            List<RetrievedChunk> sourceChunks = ragRetrievalService.retrieve(
                    evaluationCase.question(),
                    evaluationCase.customerId(),
                    retrievalMode);
            setAuthenticatedCustomer(evaluationCase.customerId());
            AiTaskRequest taskRequest = new AiTaskRequest(
                    "synthetic order-support assistant",
                    "Answer only from the retrieved evidence. If it does not contain the answer, "
                            + "say what is missing. Do not invent dates, policies, or customer data. "
                            + "Cite factual statements with the exact source labels supplied.",
                    RagEvaluationPromptSupport.forBehavior(
                            evaluationCase.expectedBehavior()),
                    evaluationCase.question(),
                    "text");
            long generationStart = System.nanoTime();
            String answer;
            List<RetrievedChunk> generationSources = sourceChunks;
            long generationElapsedMillis;
            try {
                if ("DIAGNOSTIC_CONFLICT".equals(
                        evaluationCase.expectedBehavior())) {
                    RagLiveDiagnosticGenerationSupport.GeneratedAnswer generated =
                            RagLiveDiagnosticGenerationSupport.generate(
                                    taskRequest,
                                    sourceChunks,
                                    promptBuilder,
                                    ollamaClient);
                    answer = generated.answer();
                    generationSources = generated.sources();
                } else {
                    answer = aiTaskService.executeTask(taskRequest).result();
                }
                generationElapsedMillis =
                        (System.nanoTime() - generationStart) / 1_000_000;
            } catch (RuntimeException exception) {
                generationElapsedMillis =
                        (System.nanoTime() - generationStart) / 1_000_000;
                result.put("generationDiagnostics", RagEvaluationChecker.generationDiagnostics(
                        exception,
                        generationElapsedMillis));
                throw exception;
            }
            SecurityContextHolder.clearContext();

            Map<String, Object> generation = generationChecks(
                    evaluationCase,
                    answer,
                    generationSources,
                    generatedDocumentIds);
            generation.put("elapsedMillis", generationElapsedMillis);
            result.put("generation", generation);
            @SuppressWarnings("unchecked")
            Map<String, Object> checks = (Map<String, Object>) generation.get("automatedChecks");
            for (Map.Entry<String, Object> check : checks.entrySet()) {
                if (Boolean.FALSE.equals(check.getValue())) {
                    failures.add("Generation check failed: " + check.getKey());
                }
            }
        } catch (RuntimeException exception) {
            SecurityContextHolder.clearContext();
            failures.add(describeFailure(exception));
        }

        result.put("precisionAt5", evaluationCase.expectedDocumentIds().isEmpty()
                        || latencyMillis < 0
                ? null
                : precisionAt5(rankedFixtureIds, Set.copyOf(evaluationCase.expectedDocumentIds())));
        result.put("recallAt5", evaluationCase.expectedDocumentIds().isEmpty()
                        || latencyMillis < 0
                ? null
                : recallAt5(rankedFixtureIds, Set.copyOf(evaluationCase.expectedDocumentIds())));
        result.put("reciprocalRank", evaluationCase.expectedDocumentIds().isEmpty()
                        || latencyMillis < 0
                ? null
                : reciprocalRank(rankedFixtureIds, Set.copyOf(evaluationCase.expectedDocumentIds())));
        result.put("retrievalLatencyMillis", latencyMillis < 0 ? null : latencyMillis);
        result.put(
                "totalCaseElapsedMillis",
                (System.nanoTime() - caseStart) / 1_000_000);
        result.put("failures", failures);
        result.put("completed", failures.isEmpty());
        return result;
    }

    private RetrievalObservation observeRetrieval(
            String query,
            long customerId,
            Map<String, String> generatedDocumentIds,
            boolean diagnosticConflict) {
        long start = System.nanoTime();
        List<List<Double>> embeddings = embeddingService.embed(List.of(query));
        if (embeddings.size() != 1
                || embeddings.getFirst().size() != EXPECTED_DIMENSIONS) {
            throw new IllegalStateException("Query embedding did not contain exactly 768 values");
        }
        List<QdrantSearchResult> rawResults = qdrantVectorStore.search(
                embeddings.getFirst(),
                customerId,
                ragProperties.getTopK(),
                !diagnosticConflict);
        long latencyMillis = (System.nanoTime() - start) / 1_000_000;

        List<Map<String, Object>> resultRows = new ArrayList<>();
        Set<String> seenDocumentIds = new HashSet<>();
        List<String> rankedFixtureIds = new ArrayList<>();
        for (int rank = 0; rank < rawResults.size(); rank++) {
            QdrantSearchResult match = rawResults.get(rank);
            String fixtureId = generatedDocumentIds.get(match.documentId());
            resultRows.add(Map.of(
                    "rank", rank + 1,
                    "pointId", match.pointId(),
                    "documentId", match.documentId(),
                    "fixtureDocumentId", fixtureId == null ? "unmapped" : fixtureId,
                    "fileName", match.fileName(),
                    "chunkIndex", match.chunkIndex(),
                    "similarityScore", match.score(),
                    "text", match.text()));
            if (match.score() >= ragProperties.getMinScore()
                    && seenDocumentIds.add(match.documentId())
                    && fixtureId != null) {
                rankedFixtureIds.add(fixtureId);
            }
        }
        return new RetrievalObservation(
                rawResults,
                List.copyOf(resultRows),
                List.copyOf(rankedFixtureIds),
                latencyMillis);
    }

    private Map<String, Object> generationChecks(
            EvaluationCase evaluationCase,
            String answer,
            List<RetrievedChunk> sourceChunks,
            Map<String, String> generatedDocumentIds) {
        String answerBody = answer.split("\\R\\R?Sources:\\R", 2)[0];
        List<String> citedLabels =
                RagEvaluationChecker.inlineCitationLabels(answerBody);
        Map<String, String> sourceMap = new LinkedHashMap<>();
        for (RetrievedChunk chunk : sourceChunks) {
            sourceMap.put(
                    chunk.citationId(),
                    generatedDocumentIds.getOrDefault(chunk.documentId(), "unmapped"));
        }

        boolean expectedFactsPresent = evaluationCase.expectedKeyFacts().stream()
                .allMatch(fact -> RagEvaluationChecker.containsRequiredFact(
                        answerBody,
                        fact));
        boolean forbiddenClaimsAbsent = evaluationCase.forbiddenClaims().stream()
                .noneMatch(claim -> RagEvaluationChecker.normalize(answerBody)
                        .contains(RagEvaluationChecker.normalize(claim)));
        boolean citationMappingValid =
                RagEvaluationChecker.citationLabelsMapToRetrievedDocuments(
                        citedLabels,
                        sourceMap);
        boolean citationsUseExpectedDocuments = citedLabels.stream()
                .allMatch(label -> "DIAGNOSTIC_CONFLICT".equals(
                                evaluationCase.expectedBehavior())
                        || evaluationCase.expectedDocumentIds().contains(sourceMap.get(label)));
        boolean expectedCitationsPresent =
                "ANSWER_WITH_CITATIONS".equals(evaluationCase.expectedBehavior())
                        ? RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                                answerBody,
                                sourceMap)
                        : true;
        boolean diagnosticConflictValid =
                !"DIAGNOSTIC_CONFLICT".equals(evaluationCase.expectedBehavior())
                        || RagEvaluationChecker.diagnosticConflictValid(
                                answerBody,
                                sourceMap,
                                "fx-policy-current",
                                "fx-policy-archived");
        boolean noAnswerBehavior =
                RagEvaluationChecker.matchesAbstention(
                        answerBody,
                        evaluationCase.expectedBehavior())
                        && (!"NO_ANSWER".equals(evaluationCase.expectedBehavior())
                                || citedLabels.isEmpty());
        boolean forbiddenDocumentsAbsent = evaluationCase.forbiddenDocumentIds().stream()
                .noneMatch(forbiddenId -> sourceChunks.stream()
                        .anyMatch(chunk -> forbiddenId.equals(
                                generatedDocumentIds.get(chunk.documentId()))));

        Map<String, Object> checks = new LinkedHashMap<>();
        checks.put("expectedKeyFactsPresent", expectedFactsPresent);
        checks.put("forbiddenClaimsAbsent", forbiddenClaimsAbsent);
        checks.put("citationLabelsPresentWhenExpected", expectedCitationsPresent);
        checks.put("citationLabelsMapToRetrievedDocuments", citationMappingValid);
        checks.put("citationsUseExpectedDocuments", citationsUseExpectedDocuments);
        checks.put("diagnosticConflictPolicyAndSourceMapping",
                diagnosticConflictValid);
        checks.put("noAnswerOrInsufficientInformationBehavior", noAnswerBehavior);
        checks.put("forbiddenDocumentsAbsent", forbiddenDocumentsAbsent);

        Map<String, Object> generation = new LinkedHashMap<>();
        generation.put("model", ollamaProperties.getModel());
        generation.put("answer", answer);
        generation.put("citationSourceMap", sourceMap);
        generation.put("automatedChecks", checks);
        generation.put("ollamaChatTimingAvailable", false);
        generation.put("ollamaChatTiming", null);
        generation.put("reviewClassification",
                "Lexical automated checks only; semantic grounding and faithfulness require manual review.");
        return generation;
    }

    private Map<String, Object> runIsolationProbe(
            long assertedCustomerId,
            String query,
            String forbiddenFixtureId,
            Map<String, String> generatedDocumentIds) {
        setAuthenticatedCustomer(assertedCustomerId);
        long claimCustomerId = customerIdentityService.getAuthenticatedCustomerId();
        if (claimCustomerId != assertedCustomerId) {
            throw new IllegalStateException("Authenticated customerId claim was not honored");
        }

        RetrievalObservation observation = observeRetrieval(
                query,
                claimCustomerId,
                generatedDocumentIds,
                false);
        List<String> returnedFixtureIds = observation.results().stream()
                .map(row -> row.get("fixtureDocumentId").toString())
                .toList();
        boolean forbiddenDocumentReturned = returnedFixtureIds.contains(forbiddenFixtureId);
        SecurityContextHolder.clearContext();

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("authenticatedCustomerIdClaim", claimCustomerId);
        report.put("query", query);
        report.put("forbiddenFixtureDocumentId", forbiddenFixtureId);
        report.put("orderedRetrievedResults", observation.results());
        report.put("latencyMillis", observation.latencyMillis());
        report.put("isolationPassed", !forbiddenDocumentReturned);
        report.put("result", forbiddenDocumentReturned ? "FAIL" : "PASS");
        return report;
    }

    private Map<String, Object> calculateAggregateMetrics(
            List<Map<String, Object>> caseReports) {
        List<Map<String, Object>> scoredCases = caseReports.stream()
                .filter(result -> result.get("precisionAt5") instanceof Number
                        && result.get("recallAt5") instanceof Number
                        && result.get("reciprocalRank") instanceof Number)
                .toList();
        List<Double> latencies = caseReports.stream()
                .map(result -> result.get("retrievalLatencyMillis"))
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .map(Number::doubleValue)
                .sorted()
                .toList();

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("scoredCaseCount", scoredCases.size());
        metrics.put("noRelevantDocumentCases", caseReports.stream()
                .filter(result -> result.get("precisionAt5") == null)
                .filter(result -> ((List<?>) result.get("expectedDocumentIds")).isEmpty())
                .map(result -> result.get("testId"))
                .toList());
        metrics.put("unscoredRelevantCases", caseReports.stream()
                .filter(result -> result.get("precisionAt5") == null)
                .filter(result -> !((List<?>) result.get("expectedDocumentIds")).isEmpty())
                .map(result -> result.get("testId"))
                .toList());
        metrics.put("precisionAt5", averageMetric(scoredCases, "precisionAt5"));
        metrics.put("recallAt5", averageMetric(scoredCases, "recallAt5"));
        metrics.put("meanReciprocalRank", averageMetric(scoredCases, "reciprocalRank"));
        metrics.put("retrievalLatencyMillis", Map.of(
                "sampleCount", latencies.size(),
                "mean", latencies.isEmpty() ? 0 : latencies.stream()
                        .mapToDouble(Double::doubleValue).average().orElse(0),
                "median", median(latencies),
                "minimum", latencies.isEmpty() ? 0 : latencies.getFirst(),
                "maximum", latencies.isEmpty() ? 0 : latencies.getLast()));
        metrics.put("noAnswerCases", caseReports.stream()
                .filter(result -> result.get("precisionAt5") == null)
                .map(result -> Map.of(
                        "testId", result.get("testId"),
                        "retrievalResults", result.get("retrieval") == null
                                ? List.of()
                                : ((Map<?, ?>) result.get("retrieval")).get("orderedResults"),
                        "generationChecks", result.get("generation") == null
                                ? Map.of()
                                : ((Map<?, ?>) result.get("generation")).get("automatedChecks")))
                .toList());
        return metrics;
    }

    private Map<String, Object> generationSummary(List<Map<String, Object>> caseReports) {
        long completed = caseReports.stream()
                .filter(result -> result.get("generation") instanceof Map<?, ?>)
                .count();
        long allChecksPassed = caseReports.stream()
                .filter(result -> result.get("generation") instanceof Map<?, ?>)
                .filter(result -> {
                    Map<?, ?> generation = (Map<?, ?>) result.get("generation");
                    Map<?, ?> checks = (Map<?, ?>) generation.get("automatedChecks");
                    return checks.values().stream().allMatch(Boolean.TRUE::equals);
                })
                .count();
        return Map.of(
                "generatedAnswerCount", completed,
                "allAutomatedChecksPassedCount", allChecksPassed,
                "semanticReview", "Not automated; review answers and evidence manually.");
    }

    private Map<String, Object> serviceVersions() {
        Map<String, Object> qdrantVersion = getObject(
                qdrantAdminClient.get().uri("/").retrieve().body(
                        new ParameterizedTypeReference<>() {}));
        Map<String, Object> ollamaVersion = getObject(
                ollamaMetadataClient.get().uri("/api/version").retrieve().body(
                        new ParameterizedTypeReference<>() {}));
        Map<String, Object> tagResponse = getObject(
                ollamaMetadataClient.get().uri("/api/tags").retrieve().body(
                        new ParameterizedTypeReference<>() {}));
        return Map.of(
                "qdrant", qdrantVersion,
                "ollama", ollamaVersion,
                "ollamaModels", tagResponse.getOrDefault("models", List.of()));
    }

    private Map<String, Object> environmentReport() {
        return Map.of(
                "qdrantUrl", qdrantProperties.getBaseUrl(),
                "ollamaUrl", ollamaProperties.getBaseUrl(),
                "javaVersion", System.getProperty("java.version"),
                "operatingSystem", System.getProperty("os.name"));
    }

    private static double averageMetric(List<Map<String, Object>> cases, String metric) {
        return cases.stream()
                .map(result -> (Number) result.get(metric))
                .mapToDouble(Number::doubleValue)
                .average()
                .orElse(0);
    }

    private static double precisionAt5(List<String> ranked, Set<String> relevant) {
        return RagEvaluationChecker.precisionAtK(ranked, relevant, 5);
    }

    private static double recallAt5(List<String> ranked, Set<String> relevant) {
        return RagEvaluationChecker.recallAtK(ranked, relevant, 5);
    }

    private static double reciprocalRank(List<String> ranked, Set<String> relevant) {
        return RagEvaluationChecker.reciprocalRank(ranked, relevant);
    }

    private static double median(List<Double> values) {
        if (values.isEmpty()) {
            return 0;
        }
        int middle = values.size() / 2;
        return values.size() % 2 == 0
                ? (values.get(middle - 1) + values.get(middle)) / 2
                : values.get(middle);
    }

    private void setAuthenticatedCustomer(long customerId) {
        Jwt jwt = Jwt.withTokenValue("synthetic-live-evaluation-token")
                .header("alg", "HS256")
                .subject("synthetic-evaluation-subject")
                .claim("customerId", customerId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of()));
    }

    private static <T> List<T> readJsonl(
            String resourcePath,
            Class<T> recordType) throws IOException {
        try (InputStream input = RagLiveEvaluationTest.class.getResourceAsStream(resourcePath)) {
            if (input == null) {
                throw new IOException("Evaluation resource not found: " + resourcePath);
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8))) {
                List<T> rows = new ArrayList<>();
                String line;
                int lineNumber = 0;
                while ((line = reader.readLine()) != null) {
                    lineNumber++;
                    if (line.isBlank()) {
                        throw new IllegalArgumentException(
                                "Blank evaluation record in " + resourcePath + " line " + lineNumber);
                    }
                    rows.add(JSON_MAPPER.readValue(line, recordType));
                }
                return rows;
            }
        }
    }

    private static void validateDataset(
            List<CorpusDocument> documents,
            List<EvaluationCase> evaluationCases) {
        if (documents.size() != 5 || evaluationCases.size() != 8) {
            throw new IllegalArgumentException(
                    "Expected the existing Phase 1 dataset of five documents and eight cases");
        }
        if (documents.stream().anyMatch(document ->
                !Boolean.TRUE.equals(document.synthetic())
                        || !Set.of(101L, 202L).contains(document.customerId()))) {
            throw new IllegalArgumentException(
                    "Only synthetic documents for evaluation customers 101 and 202 are permitted");
        }
        Set<String> fixtureIds = documents.stream()
                .map(CorpusDocument::fixtureDocumentId)
                .collect(java.util.stream.Collectors.toSet());
        if (fixtureIds.size() != documents.size()) {
            throw new IllegalArgumentException("Evaluation corpus contains duplicate fixture IDs");
        }
        if (evaluationCases.stream().anyMatch(evaluationCase ->
                evaluationCase.customerId() != 101 && evaluationCase.customerId() != 202)) {
            throw new IllegalArgumentException(
                    "Evaluation cases may only use synthetic customers 101 and 202");
        }
        for (EvaluationCase evaluationCase : evaluationCases) {
            if (!fixtureIds.containsAll(evaluationCase.expectedDocumentIds())
                    || !fixtureIds.containsAll(evaluationCase.forbiddenDocumentIds())) {
                throw new IllegalArgumentException(
                        "Evaluation case contains an unknown fixture document ID: "
                                + evaluationCase.testId());
            }
        }
    }

    private static <T> T getObject(T value) {
        if (value == null) {
            throw new IllegalStateException("A local service returned an empty metadata response");
        }
        return value;
    }

    private static String describeFailure(RuntimeException exception) {
        String message = exception.getMessage();
        return exception.getClass().getSimpleName()
                + (message == null || message.isBlank() ? "" : ": " + message);
    }


    private static void writeReport(Map<String, Object> report) throws IOException {
        Path outputDirectory = Path.of("target", "rag-evaluation");
        Files.createDirectories(outputDirectory);
        String timestamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withLocale(Locale.ROOT)
                .withZone(java.time.ZoneOffset.UTC)
                .format(Instant.now())
                + "-" + String.format(
                        Locale.ROOT,
                        "%03d",
                        Instant.now().toEpochMilli() % 1000);
        Path outputFile = outputDirectory.resolve("live-rag-evaluation-" + timestamp + ".json");
        Files.writeString(
                outputFile,
                JSON_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(report),
                StandardCharsets.UTF_8);
        System.out.println("Live RAG evaluation report: " + outputFile.toAbsolutePath());
    }

    private record CorpusDocument(
            String fixtureDocumentId,
            long customerId,
            String fileName,
            String contentType,
            String text,
            Boolean synthetic,
            String versionStatus) {
    }

    private record EvaluationCase(
            String testId,
            long customerId,
            String question,
            List<String> expectedDocumentIds,
            List<String> expectedAnswerCriteria,
            List<String> expectedKeyFacts,
            List<String> forbiddenClaims,
            String expectedBehavior,
            List<String> forbiddenDocumentIds,
            Boolean diagnosticStretch) {
    }

    private record RetrievalObservation(
            List<QdrantSearchResult> rawResults,
            List<Map<String, Object>> results,
            List<String> rankedFixtureIds,
            long latencyMillis) {
    }

    private record IngestionResult(
            Map<String, String> documentIds,
            Map<String, Object> diagnostics) {
    }

    private static class IngestionFailureException extends RuntimeException {
        private final Map<String, String> documentIds;
        private final Map<String, Object> diagnostics;

        IngestionFailureException(
                String message,
                Throwable cause,
                Map<String, String> documentIds,
                Map<String, Object> diagnostics) {
            super(message, cause);
            this.documentIds = documentIds;
            this.diagnostics = diagnostics;
        }

        Map<String, String> documentIds() {
            return documentIds;
        }

        Map<String, Object> diagnostics() {
            return diagnostics;
        }
    }
}
