package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class LiveIngestionDiagnosticsTest {

    @Test
    void recordsFixtureLevelSuccessAndGeneratedDocumentId() {
        Map<String, Object> attempt =
                LiveIngestionDiagnostics.createFixtureAttempt(
                        "fx-policy-current",
                        "synthetic-current-returns.txt",
                        101,
                        "current");
        LiveIngestionDiagnostics.markSuccess(
                attempt,
                "d04842a4-e718-45e8-a584-0b0528d0c53f",
                1);

        assertEquals("SUCCESS", attempt.get("result"));
        assertEquals(
                "d04842a4-e718-45e8-a584-0b0528d0c53f",
                attempt.get("generatedDocumentId"));
        assertEquals(true, attempt.get("upsertResponseReceived"));
    }

    @Test
    void recordsTimeoutAndPartialIngestionWithoutGuessing() {
        Map<String, Object> attempt =
                LiveIngestionDiagnostics.createFixtureAttempt(
                        "fx-policy-current",
                        "synthetic-current-returns.txt",
                        101,
                        "current");
        LiveIngestionDiagnostics.markFailure(
                attempt,
                "QdrantClientException: Qdrant request timed out",
                null,
                true,
                null);

        Map<String, Object> diagnostics =
                LiveIngestionDiagnostics.operationDiagnostics(
                        new ArrayList<>(List.of(attempt)),
                        0,
                        false,
                        false);

        assertEquals("FAILED", attempt.get("result"));
        assertEquals(true, attempt.get("timeout"));
        assertEquals(false, attempt.get("upsertResponseReceived"));
        assertEquals(
                "PARTIAL_INGESTION_UNCONFIRMED",
                diagnostics.get("operationState"));
        assertEquals(0, diagnostics.get("confirmedGeneratedDocumentCount"));
    }

    @Test
    void recordsHttpStatusAndSanitizedResponseDetails() {
        Map<String, Object> attempt =
                LiveIngestionDiagnostics.createFixtureAttempt(
                        "fx-shipping-current",
                        "synthetic-shipping.txt",
                        101,
                        "current");
        LiveIngestionDiagnostics.markFailure(
                attempt,
                "HTTP 422",
                422,
                false,
                "{\"status\":{\"error\":\"invalid vector\"}}");

        assertEquals(Integer.valueOf(422), attempt.get("httpStatus"));
        assertEquals(false, attempt.get("timeout"));
        assertTrue(attempt.get("responseDetails").toString().contains("invalid vector"));
    }

    @Test
    void completeDiagnosticsRequireSuccessfulResponse() {
        Map<String, Object> attempt =
                LiveIngestionDiagnostics.createFixtureAttempt(
                        "fx-policy-current",
                        "synthetic-current-returns.txt",
                        101,
                        "current");
        LiveIngestionDiagnostics.markSuccess(attempt, "document-id", 1);

        Map<String, Object> diagnostics =
                LiveIngestionDiagnostics.operationDiagnostics(
                        List.of(attempt),
                        1,
                        true,
                        true);

        assertEquals("COMPLETE", diagnostics.get("operationState"));
        assertEquals(true, diagnostics.get("upsertResponseReceived"));
        assertEquals(1, diagnostics.get("confirmedGeneratedDocumentCount"));
    }
}
