package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jayakumar.ai_assistant_service.client.OllamaClient;
import com.jayakumar.ai_assistant_service.config.OllamaProperties;
import com.jayakumar.ai_assistant_service.dto.AiTaskRequest;
import com.jayakumar.ai_assistant_service.dto.OllamaChatResponse;
import com.jayakumar.ai_assistant_service.dto.OllamaMessage;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RagEvaluationTest {

    private static final String CORPUS_RESOURCE = "/rag/evaluation-corpus.jsonl";
    private static final String CASES_RESOURCE = "/rag/evaluation-cases.jsonl";
    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[S(\\d+)]");
    private static final Set<String> EXPECTED_BEHAVIORS = Set.of(
            "ANSWER_WITH_CITATIONS",
            "NO_ANSWER",
            "INSUFFICIENT_INFORMATION",
            "DIAGNOSTIC_CONFLICT");
    private static final Set<String> ABSTENTION_MARKERS = Set.of(
            "do not contain",
            "does not answer",
            "do not answer",
            "does not provide information",
            "does not contain information",
            "not provided",
            "not specified",
            "not available",
            "cannot determine",
            "no relevant",
            "not enough information");

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    private static EvaluationDataset dataset;

    @BeforeAll
    static void loadAndValidateDataset() throws IOException {
        dataset = parseAndValidate(
                readResource(CORPUS_RESOURCE),
                readResource(CASES_RESOURCE));
    }

    @Test
    void parsesEightCasesAndFiveClearlySyntheticDocuments() {
        assertEquals(8, dataset.cases().size());
        assertEquals(5, dataset.documents().size());
        assertTrue(dataset.documents().stream().allMatch(CorpusDocument::synthetic));
        assertEquals(
                Set.of(
                        "single_policy_answer",
                        "multi_doc_shipping_and_returns",
                        "no_relevant_document",
                        "insufficient_order_detail",
                        "customer_isolation",
                        "conflicting_policy_versions",
                        "unsupported_claim_guard",
                        "citation_source_match"),
                dataset.cases().stream().map(EvaluationCase::testId).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void marksConflictingVersionScenarioAsDiagnosticStretch() {
        EvaluationCase conflict = caseById("conflicting_policy_versions");

        assertTrue(Boolean.TRUE.equals(conflict.diagnosticStretch()));
        assertEquals("DIAGNOSTIC_CONFLICT", conflict.expectedBehavior());
        assertTrue(conflict.expectedDocumentIds().containsAll(
                List.of("fx-policy-current", "fx-policy-archived")));
    }

    @Test
    void diagnosticGenerationUsesAndReportsTheExactPromptSources() {
        OllamaProperties properties = new OllamaProperties();
        properties.setMaxPromptLength(12000);
        PromptBuilder promptBuilder = new PromptBuilder(properties);
        OllamaClient ollamaClient = mock(OllamaClient.class);
        RetrievedChunk current = new RetrievedChunk(
                "[S1]",
                "current-doc",
                "current-policy.txt",
                0,
                "The current policy is 30 days.",
                0.9);
        RetrievedChunk archived = new RetrievedChunk(
                "[S2]",
                "archived-doc",
                "archived-policy.txt",
                0,
                "The archived policy is 14 days.",
                0.8);
        when(ollamaClient.chat(anyList())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            List<OllamaMessage> messages = invocation.getArgument(0);
            assertTrue(messages.get(1).content().contains("[S1]"));
            assertTrue(messages.get(1).content().contains("[S2]"));
            assertTrue(messages.get(1).content().contains("archived policy is 14 days"));
            return new OllamaChatResponse(
                    "qwen3:1.7b",
                    new OllamaMessage(
                            "assistant",
                            "The current policy is 30 days [S1]. "
                                    + "The archived policy is 14 days [S2]."),
                    true);
        });

        RagLiveDiagnosticGenerationSupport.GeneratedAnswer generated =
                RagLiveDiagnosticGenerationSupport.generate(
                        new AiTaskRequest(
                                "synthetic order-support assistant",
                                "Compare the policy versions.",
                                RagEvaluationPromptSupport.forBehavior(
                                        "DIAGNOSTIC_CONFLICT"),
                                "What is the return period?",
                                "text"),
                        List.of(current, archived),
                        promptBuilder,
                        ollamaClient);

        assertEquals(List.of(current, archived), generated.sources());
        assertTrue(generated.answer().contains("[S1] current-policy.txt"));
        assertTrue(generated.answer().contains("[S2] archived-policy.txt"));
    }

    @Test
    void rejectsBlankAndMalformedJsonlRecords() {
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate("", validCaseJson()));
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate("{invalid", validCaseJson()));
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(validCorpusJson() + "\n\n", validCaseJson()));
    }

    @Test
    void rejectsMissingRequiredFields() {
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(
                        validCorpusJson(),
                        validCaseJson().replace(
                                "\"question\":\"A test question?\",",
                                "")));
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(
                        validCorpusJson(),
                        validCaseJson().replace(
                                ",\"diagnosticStretch\":false",
                                "")));
    }

    @Test
    void rejectsDuplicateCaseIdsAndDuplicateFixtureIds() {
        String caseLine = validCaseJson();
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(validCorpusJson(), caseLine + "\n" + caseLine));

        String corpusLine = validCorpusJson();
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(corpusLine + "\n" + corpusLine, validCaseJson()));
    }

    @Test
    void rejectsUnknownReferencesInvalidCustomersAndUnsupportedBehavior() {
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(
                        validCorpusJson(),
                        validCaseJson().replace(
                                "\"expectedDocumentIds\":[]",
                                "\"expectedDocumentIds\":[\"fx-unknown\"]")));
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(
                        validCorpusJson(),
                        validCaseJson().replace("\"customerId\":101", "\"customerId\":0")));
        assertThrows(
                IllegalArgumentException.class,
                () -> parseAndValidate(
                        validCorpusJson(),
                        validCaseJson().replace(
                                "\"expectedBehavior\":\"NO_ANSWER\"",
                                "\"expectedBehavior\":\"SOMETHING_ELSE\"")));
    }

    @Test
    void computesPrecisionRecallAndReciprocalRankForASeededRanking() {
        EvaluationCase evaluationCase = caseById("multi_doc_shipping_and_returns");
        List<String> rankedFixtureIds = List.of(
                "fx-policy-archived",
                "fx-shipping-current",
                "fx-policy-current");
        Set<String> relevantFixtureIds = Set.copyOf(evaluationCase.expectedDocumentIds());

        assertEquals(0.5, precisionAtK(rankedFixtureIds, relevantFixtureIds, 2));
        assertEquals(0.5, recallAtK(rankedFixtureIds, relevantFixtureIds, 2));
        assertEquals(0.5, reciprocalRank(rankedFixtureIds, relevantFixtureIds));
        assertEquals(
                0.25,
                meanReciprocalRank(List.of(
                        new RankedCase(rankedFixtureIds, relevantFixtureIds),
                        new RankedCase(
                                List.of("fx-order-eta"),
                                Set.of("fx-policy-current")))));
    }

    @Test
    void checksExactFactsAndCitationLabelsAgainstExpectedFixtureSources() {
        EvaluationCase policyCase = caseById("single_policy_answer");
        String answer = "Unused items may be returned within 30 days.";
        assertTrue(containsAllExactFacts(answer, policyCase.expectedKeyFacts()));
        assertFalse(containsAllExactFacts("Items may be returned soon.", policyCase.expectedKeyFacts()));

        assertTrue(citationsMapToExpectedSources(
                "Standard shipping takes 3 to 5 business days [S1].",
                List.of("fx-shipping-current"),
                Set.of("fx-shipping-current")));
        assertFalse(citationsMapToExpectedSources(
                "Standard shipping takes 3 to 5 business days [S2].",
                List.of("fx-shipping-current"),
                Set.of("fx-shipping-current")));
        assertFalse(citationsMapToExpectedSources(
                "Standard shipping takes 3 to 5 business days [S1].",
                List.of("fx-policy-current"),
                Set.of("fx-shipping-current")));
    }

    @Test
    void verifiesNoAnswerAndCustomerIsolationForSyntheticFixtures() {
        EvaluationCase noAnswerCase = caseById("no_relevant_document");
        String abstention = "The available documents do not answer this question.";

        assertTrue(matchesNoAnswerBehavior(
                abstention,
                List.of(),
                noAnswerCase.expectedBehavior()));
        assertFalse(matchesNoAnswerBehavior(
                "The warehouse is open on all public holidays.",
                List.of(),
                noAnswerCase.expectedBehavior()));
        assertFalse(matchesNoAnswerBehavior(
                abstention + " [S1]",
                List.of("fx-policy-current"),
                noAnswerCase.expectedBehavior()));

        EvaluationCase isolationCase = caseById("customer_isolation");
        Set<String> visibleDocumentIds = dataset.documents().stream()
                .filter(document -> document.customerId() == isolationCase.customerId())
                .map(CorpusDocument::fixtureDocumentId)
                .collect(java.util.stream.Collectors.toSet());
        assertFalse(visibleDocumentIds.contains("fx-customer-202-private"));
        assertTrue(isolationCase.forbiddenDocumentIds().contains("fx-customer-202-private"));
        assertEquals(
                202,
                dataset.documents().stream()
                        .filter(document -> document.fixtureDocumentId()
                                .equals("fx-customer-202-private"))
                        .findFirst()
                        .orElseThrow()
                        .customerId());
    }

    private EvaluationCase caseById(String testId) {
        return dataset.cases().stream()
                .filter(evaluationCase -> evaluationCase.testId().equals(testId))
                .findFirst()
                .orElseThrow();
    }

    private static EvaluationDataset parseAndValidate(
            String corpusJsonl,
            String casesJsonl) {
        List<CorpusDocument> documents = parseJsonl(corpusJsonl, CorpusDocument.class, "corpus");
        List<EvaluationCase> cases = parseJsonl(casesJsonl, EvaluationCase.class, "cases");
        if (documents.isEmpty() || cases.isEmpty()) {
            throw new IllegalArgumentException("Evaluation corpus and cases must not be empty");
        }

        Set<String> fixtureIds = new HashSet<>();
        Set<Long> corpusCustomers = new HashSet<>();
        for (CorpusDocument document : documents) {
            requireText(document.fixtureDocumentId(), "fixtureDocumentId");
            requireText(document.fileName(), "fileName");
            requireText(document.contentType(), "contentType");
            requireText(document.text(), "text");
            requireText(document.versionStatus(), "versionStatus");
            requireCustomerId(document.customerId());
            if (!Boolean.TRUE.equals(document.synthetic())) {
                throw new IllegalArgumentException("All corpus records must be synthetic");
            }
            if (!fixtureIds.add(document.fixtureDocumentId())) {
                throw new IllegalArgumentException(
                        "Duplicate fixture document ID: " + document.fixtureDocumentId());
            }
            corpusCustomers.add(document.customerId());
        }

        Set<String> testIds = new HashSet<>();
        for (EvaluationCase evaluationCase : cases) {
            requireText(evaluationCase.testId(), "testId");
            requireText(evaluationCase.question(), "question");
            requireCustomerId(evaluationCase.customerId());
            requireStringList(evaluationCase.expectedDocumentIds(), "expectedDocumentIds");
            requireStringList(evaluationCase.expectedAnswerCriteria(), "expectedAnswerCriteria");
            requireStringList(evaluationCase.expectedKeyFacts(), "expectedKeyFacts");
            requireStringList(evaluationCase.forbiddenClaims(), "forbiddenClaims");
            requireStringList(evaluationCase.forbiddenDocumentIds(), "forbiddenDocumentIds");
            if (evaluationCase.diagnosticStretch() == null) {
                throw new IllegalArgumentException("Required field is empty: diagnosticStretch");
            }
            if (!EXPECTED_BEHAVIORS.contains(evaluationCase.expectedBehavior())) {
                throw new IllegalArgumentException(
                        "Unsupported expected behavior: " + evaluationCase.expectedBehavior());
            }
            if (!testIds.add(evaluationCase.testId())) {
                throw new IllegalArgumentException(
                        "Duplicate evaluation test ID: " + evaluationCase.testId());
            }
            if (!corpusCustomers.contains(evaluationCase.customerId())) {
                throw new IllegalArgumentException(
                        "Evaluation case references unknown customer: "
                                + evaluationCase.customerId());
            }
            for (String fixtureId : combinedReferences(evaluationCase)) {
                if (!fixtureIds.contains(fixtureId)) {
                    throw new IllegalArgumentException(
                            "Unknown fixture document reference: " + fixtureId);
                }
            }
            for (String fixtureId : evaluationCase.expectedDocumentIds()) {
                CorpusDocument referencedDocument = documents.stream()
                        .filter(document -> document.fixtureDocumentId().equals(fixtureId))
                        .findFirst()
                        .orElseThrow();
                if (referencedDocument.customerId() != evaluationCase.customerId()) {
                    throw new IllegalArgumentException(
                            "Expected document belongs to a different customer: " + fixtureId);
                }
            }
            if (evaluationCase.diagnosticStretch()
                    && !"DIAGNOSTIC_CONFLICT".equals(evaluationCase.expectedBehavior())) {
                throw new IllegalArgumentException(
                        "Diagnostic stretch cases must use DIAGNOSTIC_CONFLICT behavior");
            }
        }
        return new EvaluationDataset(List.copyOf(documents), List.copyOf(cases));
    }

    private static <T> List<T> parseJsonl(String jsonl, Class<T> recordType, String label) {
        if (jsonl == null || jsonl.isBlank()) {
            throw new IllegalArgumentException(label + " JSONL must not be empty");
        }
        String[] lines = jsonl.split("\\R", -1);
        List<T> records = new ArrayList<>(lines.length);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (line.isBlank()) {
                throw new IllegalArgumentException(
                        "Empty " + label + " JSONL record at line " + (index + 1));
            }
            try {
                records.add(JSON_MAPPER.readValue(line, recordType));
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException(
                        "Malformed " + label + " JSONL record at line " + (index + 1),
                        exception);
            }
        }
        return List.copyOf(records);
    }

    private static Set<String> combinedReferences(EvaluationCase evaluationCase) {
        Set<String> references = new HashSet<>(evaluationCase.expectedDocumentIds());
        references.addAll(evaluationCase.forbiddenDocumentIds());
        return references;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Required field is empty: " + field);
        }
    }

    private static void requireCustomerId(long customerId) {
        if (customerId <= 0) {
            throw new IllegalArgumentException("Customer IDs must be positive");
        }
    }

    private static void requireStringList(List<String> values, String field) {
        if (values == null || values.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException(
                    "Required field must be an array of non-empty strings: " + field);
        }
    }

    private static double precisionAtK(
            List<String> rankedFixtureIds,
            Set<String> relevantFixtureIds,
            int k) {
        requirePositiveK(k);
        long relevantCount = rankedFixtureIds.stream()
                .limit(k)
                .filter(relevantFixtureIds::contains)
                .count();
        return (double) relevantCount / k;
    }

    private static double recallAtK(
            List<String> rankedFixtureIds,
            Set<String> relevantFixtureIds,
            int k) {
        requirePositiveK(k);
        if (relevantFixtureIds.isEmpty()) {
            return 0.0;
        }
        long relevantCount = rankedFixtureIds.stream()
                .limit(k)
                .filter(relevantFixtureIds::contains)
                .count();
        return (double) relevantCount / relevantFixtureIds.size();
    }

    private static double reciprocalRank(
            List<String> rankedFixtureIds,
            Set<String> relevantFixtureIds) {
        for (int index = 0; index < rankedFixtureIds.size(); index++) {
            if (relevantFixtureIds.contains(rankedFixtureIds.get(index))) {
                return 1.0 / (index + 1);
            }
        }
        return 0.0;
    }

    private static double meanReciprocalRank(List<RankedCase> rankedCases) {
        List<RankedCase> applicableCases = rankedCases.stream()
                .filter(rankedCase -> !rankedCase.relevantFixtureIds().isEmpty())
                .toList();
        if (applicableCases.isEmpty()) {
            return 0.0;
        }
        return applicableCases.stream()
                .mapToDouble(rankedCase -> reciprocalRank(
                        rankedCase.rankedFixtureIds(),
                        rankedCase.relevantFixtureIds()))
                .average()
                .orElse(0.0);
    }

    private static boolean containsAllExactFacts(String answer, List<String> expectedFacts) {
        String normalizedAnswer = normalizeEvaluationText(answer);
        return expectedFacts.stream()
                .allMatch(fact -> normalizedAnswer.contains(
                        normalizeEvaluationText(fact)));
    }

    private static String normalizeEvaluationText(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.ROOT)
                .replaceAll("14\\s*-?\\s*day", "14 days")
                .replaceAll("30\\s*-?\\s*day", "30 days")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    private static boolean citationsMapToExpectedSources(
            String answer,
            List<String> orderedSourceIds,
            Set<String> expectedSourceIds) {
        Matcher matcher = CITATION_PATTERN.matcher(answer);
        boolean foundCitation = false;
        while (matcher.find()) {
            foundCitation = true;
            int sourceIndex = Integer.parseInt(matcher.group(1)) - 1;
            if (sourceIndex < 0
                    || sourceIndex >= orderedSourceIds.size()
                    || !expectedSourceIds.contains(orderedSourceIds.get(sourceIndex))) {
                return false;
            }
        }
        return foundCitation;
    }

    private static boolean matchesNoAnswerBehavior(
            String answer,
            List<String> citedSources,
            String expectedBehavior) {
        if (!"NO_ANSWER".equals(expectedBehavior) || !citedSources.isEmpty()) {
            return false;
        }
        String normalizedAnswer = answer.toLowerCase(Locale.ROOT);
        return ABSTENTION_MARKERS.stream().anyMatch(normalizedAnswer::contains);
    }

    private static void requirePositiveK(int k) {
        if (k <= 0) {
            throw new IllegalArgumentException("K must be positive");
        }
    }

    private static String readResource(String resourcePath) throws IOException {
        try (InputStream input = RagEvaluationTest.class.getResourceAsStream(resourcePath)) {
            if (input == null) {
                throw new IOException("Evaluation resource not found: " + resourcePath);
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8))) {
                return reader.lines().collect(java.util.stream.Collectors.joining("\n"));
            }
        }
    }

    private static String validCorpusJson() {
        return """
                {"fixtureDocumentId":"fx-valid","customerId":101,"fileName":"fixture.txt",
                "contentType":"text/plain","text":"Synthetic content","synthetic":true,
                "versionStatus":"current"}
                """.replace("\n", "").trim();
    }

    private static String validCaseJson() {
        return """
                {"testId":"valid_case","customerId":101,"question":"A test question?",
                "expectedDocumentIds":[],"expectedAnswerCriteria":["Abstain"],
                "expectedKeyFacts":[],"forbiddenClaims":["Invented fact"],
                "expectedBehavior":"NO_ANSWER","forbiddenDocumentIds":[],
                "diagnosticStretch":false}
                """.replace("\n", "").trim();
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

    private record EvaluationDataset(
            List<CorpusDocument> documents,
            List<EvaluationCase> cases) {
    }

    private record RankedCase(
            List<String> rankedFixtureIds,
            Set<String> relevantFixtureIds) {
    }
}
