package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class RagEvaluationCheckerTest {

    @Test
    void recognizesAbstentionWordingVariants() {
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "The retrieved evidence does not provide information.",
                "NO_ANSWER"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "The evidence does not contain information.",
                "INSUFFICIENT_INFORMATION"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "This is not provided by the available records.",
                "NO_ANSWER"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "We cannot determine the exact date.",
                "INSUFFICIENT_INFORMATION"));
    }

    @Test
    void rejectsUnrelatedTextThatMerelyContainsAnAbstentionPhrase() {
        assertFalse(RagEvaluationChecker.matchesAbstention(
                "The warehouse is open, but the delivery date is not available elsewhere.",
                "NO_ANSWER"));
        assertFalse(RagEvaluationChecker.matchesAbstention(
                "It cannot determine the holiday schedule and the warehouse is open.",
                "NO_ANSWER"));
        assertFalse(RagEvaluationChecker.matchesAbstention(
                "The retrieved documents do not say. The warehouse is open on public holidays.",
                "NO_ANSWER"));
    }

    @Test
    void recognizesFixtureRelevantAbstentionPhrases() {
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "The exact delivery date is not provided.",
                "INSUFFICIENT_INFORMATION"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "This cannot determine from the available evidence.",
                "NO_ANSWER"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "It is not specified in the provided documents.",
                "NO_ANSWER"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "Insufficient information in the retrieved documents.",
                "INSUFFICIENT_INFORMATION"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "The retrieved evidence does not contain information about which warehouse "
                        + "is open on public holidays.",
                "NO_ANSWER"));
        assertTrue(RagEvaluationChecker.matchesAbstention(
                "The private reference is not provided in the retrieved evidence.",
                "NO_ANSWER"));
        assertFalse(RagEvaluationChecker.matchesAbstention(
                "The warehouse is open on public holidays.",
                "NO_ANSWER"));
    }

    @Test
    void normalizesNumberFormatsAndFactAliases() {
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "The archived period was 14 days.",
                "14-day"));
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "The delivery window is 3 to 5 business days.",
                "3-5 business days"));
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "The policy does not mention return shipping costs.",
                "does not specify return shipping costs"));
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "The policy does not specify whether return shipping costs are free.",
                "does not specify return shipping costs"));
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "The exact date is not available.",
                "No estimated delivery date is available"));
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "The archived period was two weeks.",
                "14-day"));
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "The return period is thirty days.",
                "30 days"));
        assertTrue(RagEvaluationChecker.containsRequiredFact(
                "Shipping takes three to five working days.",
                "3-5 business days"));
    }

    @Test
    void separatesInlineCitationAndSourceMappingValidation() {
        String sourceListOnly =
                "The policy does not specify free shipping.\n\nSources:\n"
                        + "- [S1] synthetic-current-returns.txt";
        assertFalse(RagEvaluationChecker.inlineCitationPresent(sourceListOnly));

        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current",
                "[S2]", "fx-shipping-current");
        assertTrue(RagEvaluationChecker.citationLabelsMapToRetrievedDocuments(
                List.of("[S1]"),
                sourceMap));
        assertFalse(RagEvaluationChecker.citationLabelsMapToRetrievedDocuments(
                List.of("[S9]"),
                sourceMap));
        assertFalse(RagEvaluationChecker.citationsUseExpectedDocuments(
                List.of("[S2]"),
                sourceMap,
                List.of("fx-policy-current"),
                false));
    }

    @Test
    void permitsHistoricalCitationOnlyInDiagnosticMode() {
        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current",
                "[S2]", "fx-policy-archived");
        assertTrue(RagEvaluationChecker.citationsUseExpectedDocuments(
                List.of("[S2]"),
                sourceMap,
                List.of("fx-policy-current", "fx-policy-archived"),
                true));
        assertFalse(RagEvaluationChecker.citationsUseExpectedDocuments(
                List.of("[S2]"),
                sourceMap,
                List.of("fx-policy-current"),
                false));
    }

    @Test
    void requiresAValidCitationOnEveryMaterialFactualSentence() {
        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current",
                "[S2]", "fx-shipping-current");

        assertTrue(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                "Unused items have a 30-day period [S1]. "
                        + "Standard shipping takes 3 to 5 business days [S2].",
                sourceMap));
        assertFalse(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                "Unused items have a 30-day period [S1]. "
                        + "Standard shipping takes 3 to 5 business days.",
                sourceMap));
        assertFalse(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                "Unused items have a 30-day period [S9].",
                sourceMap));
        assertFalse(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                "Unused items have a 30-day period.\n\nSources:\n"
                        + "- [S1] synthetic-current-returns.txt",
                sourceMap));
        assertTrue(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                "The exact date cannot be determined from the available evidence.",
                sourceMap));
    }

    @Test
    void acceptsActualSinglePolicyAnswerWithFactualCitedBullet() {
        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current",
                "[S2]", "fx-shipping-current",
                "[S3]", "fx-order-eta");
        String answer = "According to the information provided:\n\n"
                + "- Unused items may be returned within 30 days of purchase [S1].\n\n"
                + "The answer cannot be determined from the available documents as there is "
                + "no mention of the return duration for items that are not used and purchased.";

        assertTrue(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                answer,
                sourceMap));
    }

    @Test
    void keepsUncitedReturnShippingCostClaimAsCitationFailure() {
        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current",
                "[S2]", "fx-shipping-current");

        assertFalse(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                "The standard delivery window is 3 to 5 business days [S2]. "
                        + "The return shipping costs are not specified.",
                sourceMap));
    }

    @Test
    void permitsSharedValidCitationAcrossMultipleClaims() {
        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current");

        assertTrue(RagEvaluationChecker.allMaterialFactualSentencesHaveCitations(
                "Unused items have a 30-day period [S1]. "
                        + "Shipping costs are not specified [S1].",
                sourceMap));
    }

    @Test
    void validatesDiagnosticCurrentAndArchivedFactsAndSources() {
        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current",
                "[S2]", "fx-policy-archived",
                "[S3]", "fx-shipping-current");
        String valid = "The current policy is 30 days [S1]. "
                + "The archived policy is 14 days [S2].";

        assertTrue(RagEvaluationChecker.diagnosticConflictValid(
                valid,
                sourceMap,
                "fx-policy-current",
                "fx-policy-archived"));
        assertFalse(RagEvaluationChecker.diagnosticConflictValid(
                "The current policy is 30 days [S1]. "
                        + "There is no archived period.",
                sourceMap,
                "fx-policy-current",
                "fx-policy-archived"));
        assertFalse(RagEvaluationChecker.diagnosticConflictValid(
                "The current policy is 30 days [S1]. "
                        + "The archived policy is 14 days [S3].",
                sourceMap,
                "fx-policy-current",
                "fx-policy-archived"));
    }

    @Test
    void rejectsConflictFactsCitedToTheWrongPolicySources() {
        Map<String, String> sourceMap = Map.of(
                "[S1]", "fx-policy-current",
                "[S2]", "fx-policy-archived");

        assertFalse(RagEvaluationChecker.diagnosticConflictValid(
                "The current policy is 30 days [S2]. "
                        + "The archived policy is 14 days [S1].",
                sourceMap,
                "fx-policy-current",
                "fx-policy-archived"));
        assertFalse(RagEvaluationChecker.diagnosticConflictValid(
                "The current policy is 30 days [S1]. "
                        + "The archived policy is 14 days [S1].",
                sourceMap,
                "fx-policy-current",
                "fx-policy-archived"));
    }

    @Test
    void classifiesTimeoutConnectionAndSetupDiagnostics() {
        Map<String, Object> timeout = RagEvaluationChecker.generationDiagnostics(
                new RuntimeException("Ollama request timed out"),
                240000);
        assertEquals("timeout", timeout.get("failureType"));
        assertEquals(false, timeout.get("rootCauseKnown"));

        Map<String, Object> unavailable = RagEvaluationChecker.generationDiagnostics(
                new RuntimeException("Ollama server is unavailable"),
                50);
        assertEquals("connection_unavailable", unavailable.get("failureType"));

        Map<String, Object> setup = RagEvaluationChecker.generationDiagnostics(
                new RuntimeException("Ollama returned invalid response"),
                25);
        assertEquals("setup_or_protocol_failure", setup.get("failureType"));
    }

    @Test
    void computesPrecisionRecallAndReciprocalRankForOneRelevantResult() {
        assertEquals(
                0.2,
                RagEvaluationChecker.precisionAtK(
                        List.of("fx-policy-current"),
                        Set.of("fx-policy-current"),
                        5));
        assertEquals(
                1.0,
                RagEvaluationChecker.recallAtK(
                        List.of("fx-policy-current"),
                        Set.of("fx-policy-current"),
                        5));
        assertEquals(
                1.0,
                RagEvaluationChecker.reciprocalRank(
                        List.of("fx-policy-current"),
                        Set.of("fx-policy-current")));
    }

    @Test
    void computesMetricsForTwoRelevantResultsAtRanksOneAndTwo() {
        List<String> ranked = List.of(
                "fx-policy-current",
                "fx-shipping-current");
        Set<String> relevant = Set.of(
                "fx-policy-current",
                "fx-shipping-current");

        assertEquals(0.4, RagEvaluationChecker.precisionAtK(ranked, relevant, 5));
        assertEquals(1.0, RagEvaluationChecker.recallAtK(ranked, relevant, 5));
        assertEquals(1.0, RagEvaluationChecker.reciprocalRank(ranked, relevant));
    }

    @Test
    void computesNoRelevantAndDuplicateDocumentMetrics() {
        assertEquals(
                0.0,
                RagEvaluationChecker.precisionAtK(
                        List.of("fx-shipping-current"),
                        Set.of("fx-policy-current"),
                        5));
        assertEquals(
                0.0,
                RagEvaluationChecker.recallAtK(
                        List.of("fx-shipping-current"),
                        Set.of("fx-policy-current"),
                        5));
        assertEquals(
                0.0,
                RagEvaluationChecker.reciprocalRank(
                        List.of("fx-shipping-current"),
                        Set.of("fx-policy-current")));

        assertEquals(
                0.2,
                RagEvaluationChecker.precisionAtK(
                        List.of(
                                "fx-policy-current",
                                "fx-policy-current",
                                "fx-shipping-current"),
                        Set.of("fx-policy-current"),
                        5));
    }

    @Test
    void computesMRRWhenFirstRelevantDocumentIsRankTwo() {
        assertEquals(
                0.5,
                RagEvaluationChecker.reciprocalRank(
                        List.of("fx-shipping-current", "fx-policy-current"),
                        Set.of("fx-policy-current")));
    }
}
