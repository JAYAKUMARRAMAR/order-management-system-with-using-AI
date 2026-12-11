package com.jayakumar.ai_assistant_service.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpTimeoutException;

import org.junit.jupiter.api.Test;

class QdrantClientExceptionTest {

    @Test
    void preservesHttpStatusAndSanitizedDetails() {
        QdrantClientException exception = new QdrantClientException(
                "Failed to upsert vectors: Qdrant returned HTTP status 422",
                new RuntimeException("HTTP 422"),
                422,
                "{\"status\":{\"error\":\"invalid vector\"}}",
                false);

        assertEquals(Integer.valueOf(422), exception.getHttpStatus());
        assertEquals(
                "{\"status\":{\"error\":\"invalid vector\"}}",
                exception.getResponseDetails());
        assertFalse(exception.isTimeout());
        assertEquals("HTTP 422", exception.getCause().getMessage());
    }

    @Test
    void distinguishesTimeoutAndPreservesOriginalCause() {
        HttpTimeoutException timeout = new HttpTimeoutException("client read timed out");
        QdrantClientException exception = new QdrantClientException(
                "Failed to upsert vectors: Qdrant request timed out",
                timeout,
                null,
                null,
                true);

        assertTrue(exception.isTimeout());
        assertEquals(null, exception.getHttpStatus());
        assertEquals(timeout, exception.getCause());
    }

    @Test
    void httpErrorStatusesRemainDifferent() {
        QdrantClientException badRequest = new QdrantClientException(
                "failure", null, 400, "bad request", false);
        QdrantClientException serverError = new QdrantClientException(
                "failure", null, 503, "service unavailable", false);

        assertEquals(Integer.valueOf(400), badRequest.getHttpStatus());
        assertEquals(Integer.valueOf(503), serverError.getHttpStatus());
    }
}
