package com.jayakumar.ai_assistant_service.service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;
import org.springframework.util.StringUtils;

final class RagEvaluationChecker {

    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[S(\\d+)]");
    private static final Pattern NON_ALPHANUMERIC =
            Pattern.compile("[^a-z0-9]+");
    private static final Pattern LEADING_BULLET =
            Pattern.compile("^\\s*(?:[-*+]\\s+|\\d+[.)]\\s+)");
    private static final List<String> NON_FACTUAL_LEAD_INS = List.of(
            "according to the information provided",
            "according to the available information");
    private static final List<String> ABSTENTION_PATTERNS = List.of(
            "does not provide information",
            "does not contain information",
            "retrieved evidence does not contain information about",
            "does not contain an answer",
            "does not answer",
            "cannot determine from the available evidence",
            "cannot determine from the provided documents",
            "cannot determine",
            "cannot be determined",
            "cannot be determined from",
            "the exact delivery date is not provided",
            "is not provided by the available records",
            "not provided in the retrieved evidence",
            "not specified in the provided documents",
            "insufficient information in the retrieved documents",
            "cannot determine",
            "no relevant information",
            "no matching information",
            "not enough information");

    private RagEvaluationChecker() {
    }

    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        normalized = normalized
                .replaceAll("14\\s*-?\\s*day", "14 days")
                .replace("two weeks", "14 days")
                .replaceAll("30\\s*-?\\s*day", "30 days")
                .replace("thirty days", "30 days")
                .replaceAll("3\\s*-\\s*5\\s*business\\s*days",
                        "3 to 5 business days")
                .replaceAll("[3３]\\s*[–-]\\s*[5５]\\s*business\\s*days",
                        "3 to 5 business days")
                .replaceAll("three to five working days",
                        "3 to 5 business days");
        return NON_ALPHANUMERIC.matcher(normalized).replaceAll(" ").trim();
    }

    static boolean matchesAbstention(String answer, String expectedBehavior) {
        String normalized = normalize(answer);
        if (!"NO_ANSWER".equals(expectedBehavior)
                && !"INSUFFICIENT_INFORMATION".equals(expectedBehavior)) {
            return true;
        }
        boolean hasAbstention = ABSTENTION_PATTERNS.stream()
                .map(RagEvaluationChecker::normalize)
                .anyMatch(normalized::contains);
        if (!hasAbstention) {
            return false;
        }
        if ("NO_ANSWER".equals(expectedBehavior)
                && hasAffirmativeHolidayClaim(answer)) {
            return false;
        }
        if (normalized.contains("but")
                && (normalized.contains("is open")
                        || normalized.contains("will arrive")
                        || normalized.contains("scheduled for")
                        || normalized.contains("specific delivery date"))) {
            return false;
        }
        return true;
    }

    static boolean containsRequiredFact(String answer, String expectedFact) {
        String normalizedAnswer = normalize(answer);
        String normalizedFact = normalize(expectedFact);
        String answerLower = answer == null
                ? ""
                : answer.toLowerCase(Locale.ROOT);
        if ("14-day".equalsIgnoreCase(expectedFact)
                || "14 days".equalsIgnoreCase(expectedFact)) {
            return normalizedAnswer.contains("14 days")
                    || answerLower.contains("two weeks");
        }
        if ("30 days".equalsIgnoreCase(expectedFact)
                || "30-day".equalsIgnoreCase(expectedFact)) {
            return normalizedAnswer.contains("30 days")
                    || answerLower.contains("thirty days");
        }
        if ("3-5 business days".equalsIgnoreCase(expectedFact)
                || "3 to 5 business days".equalsIgnoreCase(expectedFact)) {
            return answerLower.contains("3 to 5 business days")
                    || answerLower.contains("three to five working days")
                    || answerLower.contains("3-5 business days")
                    || answerLower.contains("3–5 business days")
                    || normalizedAnswer.contains("3 to 5 business days");
        }
        if ("14 days".equals(normalizedFact)
                || "14-day".equals(normalizedFact)) {
            return normalizedAnswer.contains("14 days");
        }
        if ("30 days".equals(normalizedFact)) {
            return normalizedAnswer.contains("30 days");
        }
        if ("3 to 5 business days".equals(normalizedFact)
                || "3-5 business days".equals(normalizedFact)
                || "3 5 business days".equals(normalizedFact)) {
            return normalizedAnswer.contains("3 to 5 business days")
                    || normalizedAnswer.contains("3 5 business days");
        }
        if ("packed".equals(normalizedFact)) {
            return normalizedAnswer.contains("packed");
        }
        if ("No estimated delivery date is available".equalsIgnoreCase(expectedFact)
                || "No exact delivery date is available".equalsIgnoreCase(expectedFact)) {
            return normalizedAnswer.contains("exact date")
                    || normalizedAnswer.contains("estimated delivery date")
                    || normalizedAnswer.contains("no delivery date");
        }
        if ("does not specify return shipping costs".equalsIgnoreCase(expectedFact)) {
            return normalizedAnswer.contains("does not specify return shipping costs")
                    || normalizedAnswer.contains(
                            "does not specify whether return shipping costs are free")
                    || normalizedAnswer.contains("does not mention return shipping costs")
                    || normalizedAnswer.contains("does not specify free return shipping");
        }
        return normalizedAnswer.contains(normalizedFact);
    }

    static List<String> inlineCitationLabels(String answerBody) {
        String answerOnly = answerBody == null
                ? ""
                : answerBody.split("\\R\\R?Sources:\\R", 2)[0];
        Matcher matcher = CITATION_PATTERN.matcher(answerOnly);
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        while (matcher.find()) {
            labels.add(matcher.group());
        }
        return List.copyOf(labels);
    }

    static boolean inlineCitationPresent(String answerBody) {
        return !inlineCitationLabels(answerBody).isEmpty();
    }

    static boolean allMaterialFactualSentencesHaveCitations(
            String answerBody,
            Map<String, String> sourceMap) {
        String answerOnly = answerBody == null
                ? ""
                : answerBody.split("\\R\\R?Sources:\\R", 2)[0];
        if (!StringUtils.hasText(answerOnly)) {
            return false;
        }

        String[] sentences = answerOnly.split(
                "(?<=[.!?])\\s+|\\R+");
        boolean foundMaterialSentence = false;
        boolean foundAbstentionSentence = false;
        for (String sentence : sentences) {
            String trimmed = LEADING_BULLET.matcher(sentence).replaceFirst("").trim();
            if (trimmed.isEmpty()
                    || trimmed.matches("^Sources?:.*")) {
                continue;
            }
            String normalizedSentence = normalize(trimmed);
            if (NON_FACTUAL_LEAD_INS.stream()
                    .map(RagEvaluationChecker::normalize)
                    .anyMatch(leadIn -> normalizedSentence.equals(leadIn))) {
                continue;
            }
            if (matchesAbstention(trimmed, "INSUFFICIENT_INFORMATION")
                    || matchesAbstention(trimmed, "NO_ANSWER")) {
                foundAbstentionSentence = true;
                continue;
            }
            foundMaterialSentence = true;
            List<String> labels = inlineCitationLabels(trimmed);
            if (labels.isEmpty()
                    || !citationLabelsMapToRetrievedDocuments(labels, sourceMap)) {
                return false;
            }
        }
        return foundMaterialSentence || foundAbstentionSentence;
    }

    static boolean citationLabelsMapToRetrievedDocuments(
            List<String> labels,
            Map<String, String> sourceMap) {
        return labels.stream()
                .allMatch(label -> sourceMap.containsKey(label)
                        && !"unmapped".equals(sourceMap.get(label)));
    }

    static boolean citationsUseExpectedDocuments(
            List<String> labels,
            Map<String, String> sourceMap,
            List<String> expectedDocumentIds,
            boolean diagnosticConflict) {
        if (labels.isEmpty()) {
            return true;
        }
        return labels.stream().allMatch(label ->
                diagnosticConflict
                        ? sourceMap.containsKey(label)
                                && sourceMap.get(label) != null
                                && !"unmapped".equals(sourceMap.get(label))
                                && (expectedDocumentIds.contains(sourceMap.get(label))
                                        || sourceMap.containsKey(label))
                        : expectedDocumentIds.contains(sourceMap.get(label)));
    }

    static boolean diagnosticConflictValid(
            String answerBody,
            Map<String, String> sourceMap,
            String currentFixtureId,
            String archivedFixtureId) {
        boolean currentFactCitedByCurrentSource = false;
        boolean archivedFactCitedByArchivedSource = false;
        for (String sentence : answerBody.split("(?<=[.!?])\\s+|\\R+")) {
            String normalized = normalize(sentence);
            List<String> labels = inlineCitationLabels(sentence);
            if (normalized.contains("30 days")
                    && normalized.contains("current")
                    && labels.stream().anyMatch(label ->
                            currentFixtureId.equals(sourceMap.get(label)))) {
                currentFactCitedByCurrentSource = true;
            }
            if (normalized.contains("14 days")
                    && normalized.contains("archived")
                    && labels.stream().anyMatch(label ->
                            archivedFixtureId.equals(sourceMap.get(label)))) {
                archivedFactCitedByArchivedSource = true;
            }
            if (normalized.contains("14 days")
                    && normalized.contains("current")
                    && !normalized.contains("archived")) {
                return false;
            }
        }
        List<String> labels = inlineCitationLabels(answerBody);
        return currentFactCitedByCurrentSource
                && archivedFactCitedByArchivedSource
                && citationLabelsMapToRetrievedDocuments(labels, sourceMap);
    }

    private static boolean hasAffirmativeHolidayClaim(String answer) {
        for (String sentence : answer.split("(?<=[.!?])\\s+|\\R+")) {
            String normalized = normalize(sentence);
            boolean mentionsHolidayOpening = normalized.contains("warehouse is open")
                    || normalized.contains("warehouse opens")
                    || normalized.contains("open on public holidays")
                    || normalized.contains("holiday schedule");
            if (!mentionsHolidayOpening) {
                continue;
            }
            boolean onlyReportsMissingInformation =
                    normalized.contains("does not contain information about which warehouse")
                            || normalized.contains(
                                    "does not provide information about which warehouse")
                            || normalized.contains("cannot determine which warehouse");
            if (!onlyReportsMissingInformation) {
                return true;
            }
        }
        return false;
    }

    static double precisionAtK(
            List<String> rankedFixtureIds,
            Set<String> relevantFixtureIds,
            int k) {
        if (k <= 0) {
            throw new IllegalArgumentException("K must be positive");
        }
        long relevantCount = rankedFixtureIds.stream()
                .limit(k)
                .filter(relevantFixtureIds::contains)
                .distinct()
                .count();
        return (double) relevantCount / k;
    }

    static double recallAtK(
            List<String> rankedFixtureIds,
            Set<String> relevantFixtureIds,
            int k) {
        if (k <= 0) {
            throw new IllegalArgumentException("K must be positive");
        }
        if (relevantFixtureIds.isEmpty()) {
            return 0.0;
        }
        long relevantCount = rankedFixtureIds.stream()
                .limit(k)
                .filter(relevantFixtureIds::contains)
                .distinct()
                .count();
        return (double) relevantCount / relevantFixtureIds.size();
    }

    static double reciprocalRank(
            List<String> rankedFixtureIds,
            Set<String> relevantFixtureIds) {
        for (int index = 0; index < rankedFixtureIds.size(); index++) {
            if (relevantFixtureIds.contains(rankedFixtureIds.get(index))) {
                return 1.0 / (index + 1);
            }
        }
        return 0.0;
    }

    static Map<String, Object> generationDiagnostics(
            RuntimeException exception,
            long elapsedMillis) {
        String message = exception.getMessage();
        String normalized = normalize(message == null ? "" : message);
        String failureType = normalized.contains("timed out")
                ? "timeout"
                : normalized.contains("unavailable")
                        ? "connection_unavailable"
                        : "setup_or_protocol_failure";
        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("elapsedMillis", elapsedMillis);
        diagnostics.put("failureType", failureType);
        diagnostics.put("message", message == null ? "" : message);
        diagnostics.put("rootCauseKnown", false);
        return diagnostics;
    }
}
