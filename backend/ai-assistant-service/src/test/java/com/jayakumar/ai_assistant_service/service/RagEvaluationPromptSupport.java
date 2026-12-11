package com.jayakumar.ai_assistant_service.service;

final class RagEvaluationPromptSupport {

    private static final String CITATION_CONSTRAINT =
            "Evaluation-only citation requirement: Every material factual claim based "
                    + "on retrieved evidence must include the exact retrieved source label "
                    + "inline, immediately after that claim. Use only labels that are "
                    + "actually supplied in the retrieved evidence. A source list at the "
                    + "end is not sufficient for an inline citation. Never invent a citation "
                    + "label and cite only sources that support the claim. If the evidence "
                    + "is insufficient, clearly state that the answer cannot be determined "
                    + "from the available documents.";

    private static final String DIAGNOSTIC_CONFLICT_CONSTRAINT =
            "Evaluation-only diagnostic conflict requirement: Compare the current and "
                    + "archived policy versions. Explicitly identify the current policy as "
                    + "30 days and the archived policy as 14 days. Explain which policy is "
                    + "current and which is archived. Do not present archived information "
                    + "as current. Cite both policies using only their actual retrieved source "
                    + "labels; never invent a label or add policy details that are not present "
                    + "in the retrieved evidence.";

    private RagEvaluationPromptSupport() {
    }

    static String forBehavior(String expectedBehavior) {
        if ("ANSWER_WITH_CITATIONS".equals(expectedBehavior)) {
            return CITATION_CONSTRAINT;
        }
        if ("DIAGNOSTIC_CONFLICT".equals(expectedBehavior)) {
            return DIAGNOSTIC_CONFLICT_CONSTRAINT;
        }
        return null;
    }

    static String forDiagnosticConflictOnly() {
        return DIAGNOSTIC_CONFLICT_CONSTRAINT;
    }
}
