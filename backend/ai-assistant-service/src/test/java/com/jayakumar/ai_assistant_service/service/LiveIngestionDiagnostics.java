package com.jayakumar.ai_assistant_service.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class LiveIngestionDiagnostics {

    private LiveIngestionDiagnostics() {
    }

    static Map<String, Object> createFixtureAttempt(
            String fixtureDocumentId,
            String fileName,
            long customerId,
            String versionStatus) {
        Map<String, Object> attempt = new LinkedHashMap<>();
        attempt.put("fixtureDocumentId", fixtureDocumentId);
        attempt.put("fileName", fileName);
        attempt.put("customerId", customerId);
        attempt.put("versionStatus", versionStatus);
        attempt.put("upsertResponseReceived", false);
        attempt.put("result", "PENDING");
        return attempt;
    }

    static void markSuccess(
            Map<String, Object> attempt,
            String generatedDocumentId,
            int chunkCount) {
        attempt.put("upsertResponseReceived", true);
        attempt.put("generatedDocumentId", generatedDocumentId);
        attempt.put("chunkCount", chunkCount);
        attempt.put("result", "SUCCESS");
    }

    static void markFailure(
            Map<String, Object> attempt,
            String failure,
            Integer httpStatus,
            Boolean timeout,
            String responseDetails) {
        attempt.put("upsertResponseReceived", false);
        attempt.put("result", "FAILED");
        attempt.put("failure", failure);
        attempt.put("httpStatus", httpStatus);
        attempt.put("timeout", timeout);
        attempt.put("responseDetails", responseDetails);
    }

    static Map<String, Object> operationDiagnostics(
            List<Map<String, Object>> fixtureAttempts,
            int confirmedDocumentCount,
            boolean complete,
            boolean upsertResponseReceived) {
        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("fixtureAttempts", List.copyOf(fixtureAttempts));
        diagnostics.put("confirmedGeneratedDocumentCount", confirmedDocumentCount);
        diagnostics.put("upsertResponseReceived", upsertResponseReceived);
        diagnostics.put("operationState",
                complete ? "COMPLETE" : "PARTIAL_INGESTION_UNCONFIRMED");
        return diagnostics;
    }
}
