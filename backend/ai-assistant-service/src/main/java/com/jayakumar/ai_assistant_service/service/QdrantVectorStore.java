package com.jayakumar.ai_assistant_service.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import com.jayakumar.ai_assistant_service.config.QdrantProperties;
import com.jayakumar.ai_assistant_service.dto.QdrantCollectionInfo;
import com.jayakumar.ai_assistant_service.dto.QdrantDocumentChunk;
import com.jayakumar.ai_assistant_service.dto.QdrantSearchResult;
import com.jayakumar.ai_assistant_service.exception.QdrantClientException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Service
public class QdrantVectorStore {

    private static final ParameterizedTypeReference<Map<String, Object>> RESPONSE_TYPE =
            new ParameterizedTypeReference<>() {};

    private final RestClient restClient;
    private final QdrantProperties properties;
    private boolean collectionReady;

    public QdrantVectorStore(
            @Qualifier("qdrantRestClient") RestClient restClient,
            QdrantProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    public QdrantCollectionInfo getCollectionInfo() {
        Map<String, Object> response = execute("read collection information", () ->
                restClient.get()
                        .uri("/collections/{collection}", properties.getCollectionName())
                        .retrieve()
                        .body(RESPONSE_TYPE));

        Map<?, ?> result = response == null ? null : mapField(response, "result");
        Map<?, ?> config = result == null ? null : mapField(result, "config");
        Map<?, ?> params = config == null ? null : mapField(config, "params");
        Map<?, ?> vectors = params == null ? null : mapField(params, "vectors");
        Map<?, ?> vector = vectors == null ? null : mapField(vectors, properties.getVectorName());
        if (result == null || vector == null) {
            throw new QdrantClientException("Qdrant returned invalid collection information");
        }

        String status = stringField(result, "status");
        int vectorSize = numberField(vector, "size", -1).intValue();
        String distance = stringField(vector, "distance");
        if (!StringUtils.hasText(status)
                || vectorSize <= 0
                || !StringUtils.hasText(distance)) {
            throw new QdrantClientException("Qdrant returned invalid collection information");
        }

        return new QdrantCollectionInfo(
                properties.getCollectionName(),
                status,
                properties.getVectorName(),
                vectorSize,
                distance);
    }

    public QdrantCollectionInfo verifyCollection() {
        QdrantCollectionInfo info = getCollectionInfo();
        if (!"green".equalsIgnoreCase(info.status())
                && !"yellow".equalsIgnoreCase(info.status())) {
            throw new QdrantClientException("Qdrant collection is not healthy");
        }
        if (info.vectorSize() != properties.getVectorSize()
                || !properties.getDistance().equalsIgnoreCase(info.distance())) {
            throw new QdrantClientException(
                    "Qdrant collection vector configuration does not match application settings");
        }
        return info;
    }

    public synchronized void ensureCollection() {
        if (collectionReady) {
            return;
        }

        try {
            verifyCollection();
        } catch (QdrantClientException exception) {
            if (!hasHttpStatus(exception, 404)) {
                throw exception;
            }
            try {
                createCollection();
            } catch (QdrantClientException createException) {
                if (!hasHttpStatus(createException, 409)) {
                    throw createException;
                }
            }
        }

        verifyCollection();
        ensureCustomerIdIndex();
        ensureStatusIndexes();
        collectionReady = true;
    }

    public void upsert(UUID pointId, List<Double> vector, Long customerId) {
        validateCustomerId(customerId);
        validateVector(vector);
        if (pointId == null) {
            throw new IllegalArgumentException("Point ID is required");
        }

        Map<String, Object> point = Map.of(
                "id", pointId.toString(),
                "vector", Map.of(properties.getVectorName(), vector),
                "payload", Map.of("customer_id", customerId));
        upsertPoints(List.of(point));
    }

    public void upsertDocumentChunks(List<QdrantDocumentChunk> chunks, Long customerId) {
        validateCustomerId(customerId);
        if (chunks == null || chunks.isEmpty()) {
            throw new IllegalArgumentException("At least one document chunk is required");
        }

        List<Map<String, Object>> points = new ArrayList<>(chunks.size());
        for (QdrantDocumentChunk chunk : chunks) {
            validateDocumentChunk(chunk);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("customer_id", customerId);
            payload.put("document_id", chunk.documentId().toString());
            payload.put("file_name", chunk.fileName());
            payload.put("content_type", chunk.contentType());
            payload.put("chunk_index", chunk.chunkIndex());
            payload.put("text", chunk.text());
            if (StringUtils.hasText(chunk.versionStatus())) {
                payload.put("version_status", chunk.versionStatus());
            }
            if (StringUtils.hasText(chunk.documentStatus())) {
                payload.put("document_status", chunk.documentStatus());
            }
            points.add(Map.of(
                    "id", chunk.pointId().toString(),
                    "vector", Map.of(properties.getVectorName(), chunk.vector()),
                    "payload", payload));
        }

        upsertPoints(points);
    }

    private void upsertPoints(List<Map<String, Object>> points) {
        Map<String, Object> response = execute("upsert vectors", () ->
                restClient.put()
                        .uri("/collections/{collection}/points?wait=true",
                                properties.getCollectionName())
                        .body(Map.of("points", points))
                        .retrieve()
                        .body(RESPONSE_TYPE));

        Map<?, ?> result = response == null ? null : mapField(response, "result");
        if (result == null || !"completed".equalsIgnoreCase(stringField(result, "status"))) {
            throw new QdrantClientException("Qdrant did not confirm the vector upsert");
        }
    }

    public List<QdrantSearchResult> search(
            List<Double> queryVector,
            Long customerId,
            int limit) {
        return search(queryVector, customerId, limit, false);
    }

    public List<QdrantSearchResult> search(
            List<Double> queryVector,
            Long customerId,
            int limit,
            boolean currentOnly) {
        validateCustomerId(customerId);
        validateVector(queryVector);
        if (limit <= 0) {
            throw new IllegalArgumentException("Search limit must be positive");
        }

        Map<String, Object> customerFilter = new LinkedHashMap<>();
        customerFilter.put("must", List.of(Map.of(
                "key", "customer_id",
                "match", Map.of("value", customerId))));
        if (currentOnly) {
            customerFilter.put("must_not", List.of(
                    Map.of(
                            "key", "version_status",
                            "match", Map.of("value", "archived")),
                    Map.of(
                            "key", "version_status",
                            "match", Map.of("value", "superseded")),
                    Map.of(
                            "key", "document_status",
                            "match", Map.of("value", "archived")),
                    Map.of(
                            "key", "document_status",
                            "match", Map.of("value", "superseded"))));
        }
        Map<String, Object> request = Map.of(
                "query", queryVector,
                "using", properties.getVectorName(),
                "filter", customerFilter,
                "limit", limit,
                "with_payload", List.of(
                        "document_id",
                        "file_name",
                        "content_type",
                        "chunk_index",
                        "text",
                        "version_status",
                        "document_status"),
                "with_vector", false);

        Map<String, Object> response = execute("search vectors", () ->
                restClient.post()
                        .uri("/collections/{collection}/points/query",
                                properties.getCollectionName())
                        .body(request)
                        .retrieve()
                        .body(RESPONSE_TYPE));

        Map<?, ?> result = response == null ? null : mapField(response, "result");
        Object pointsValue = result == null ? null : result.get("points");
        if (!(pointsValue instanceof List<?> points)) {
            throw new QdrantClientException("Qdrant returned invalid search results");
        }

        List<QdrantSearchResult> searchResults = new ArrayList<>(points.size());
        for (Object pointValue : points) {
            Map<?, ?> point = asMap(pointValue);
            Object id = point == null ? null : point.get("id");
            Object score = point == null ? null : point.get("score");
            Map<?, ?> payload = point == null ? null : asMap(point.get("payload"));
            Object documentId = payload == null ? null : payload.get("document_id");
            Object fileName = payload == null ? null : payload.get("file_name");
            Object contentType = payload == null ? null : payload.get("content_type");
            Object chunkIndex = payload == null ? null : payload.get("chunk_index");
            Object text = payload == null ? null : payload.get("text");
            Object versionStatus = payload == null ? null : payload.get("version_status");
            Object documentStatus = payload == null ? null : payload.get("document_status");
            if (id == null
                    || !StringUtils.hasText(id.toString())
                    || !(score instanceof Number numericScore)
                    || !Double.isFinite(numericScore.doubleValue())
                    || !(documentId instanceof String documentIdString)
                    || !StringUtils.hasText(documentIdString)
                    || !(fileName instanceof String fileNameString)
                    || !StringUtils.hasText(fileNameString)
                    || !(contentType instanceof String contentTypeString)
                    || !StringUtils.hasText(contentTypeString)
                    || !(chunkIndex instanceof Number numericChunkIndex)
                    || numericChunkIndex.intValue() < 0
                    || numericChunkIndex.doubleValue() != numericChunkIndex.intValue()
                    || !(text instanceof String textString)
                    || !StringUtils.hasText(textString)) {
                throw new QdrantClientException("Qdrant returned invalid search results");
            }
            searchResults.add(new QdrantSearchResult(
                    id.toString(),
                    numericScore.doubleValue(),
                    documentIdString,
                    fileNameString,
                    contentTypeString,
                    numericChunkIndex.intValue(),
                    textString,
                    versionStatus instanceof String versionStatusString
                            ? versionStatusString
                            : null,
                    documentStatus instanceof String documentStatusString
                            ? documentStatusString
                            : null));
        }
        return List.copyOf(searchResults);
    }

    private void createCollection() {
        Map<String, Object> response = execute("create collection", () ->
                restClient.put()
                        .uri("/collections/{collection}", properties.getCollectionName())
                        .body(Map.of(
                                "vectors",
                                Map.of(
                                        properties.getVectorName(),
                                        Map.of(
                                                "size", properties.getVectorSize(),
                                                "distance", properties.getDistance()))))
                        .retrieve()
                        .body(RESPONSE_TYPE));

        if (response == null || !Boolean.TRUE.equals(response.get("result"))) {
            throw new QdrantClientException("Qdrant did not confirm collection creation");
        }
    }

    private void ensureCustomerIdIndex() {
        try {
            Map<String, Object> response = execute("create customer filter index", () ->
                    restClient.put()
                            .uri("/collections/{collection}/index",
                                    properties.getCollectionName())
                            .body(Map.of(
                                    "field_name", "customer_id",
                                    "field_schema", "integer"))
                            .retrieve()
                            .body(RESPONSE_TYPE));

            Object status = response == null ? null : response.get("status");
            if (!(status instanceof String statusValue) || !StringUtils.hasText(statusValue)) {
                throw new QdrantClientException(
                        "Qdrant did not confirm the customer filter index");
            }
        } catch (QdrantClientException exception) {
            if (!hasHttpStatus(exception, 409)) {
                throw exception;
            }
        }
    }

    private void ensureStatusIndexes() {
        for (String fieldName : List.of("version_status", "document_status")) {
            try {
                Map<String, Object> response = execute("create status filter index", () ->
                        restClient.put()
                                .uri("/collections/{collection}/index",
                                        properties.getCollectionName())
                                .body(Map.of(
                                        "field_name", fieldName,
                                        "field_schema", "keyword"))
                                .retrieve()
                                .body(RESPONSE_TYPE));

                Object status = response == null ? null : response.get("status");
                if (!(status instanceof String statusValue) || !StringUtils.hasText(statusValue)) {
                    throw new QdrantClientException(
                            "Qdrant did not confirm the status filter index");
                }
            } catch (QdrantClientException exception) {
                if (!hasHttpStatus(exception, 409)) {
                    throw exception;
                }
            }
        }
    }

    private <T> T execute(String operation, Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            String details = sanitizeResponseDetails(
                    exception.getResponseBodyAsString());
            throw new QdrantClientException(
                    "Failed to " + operation + ": Qdrant returned HTTP status "
                            + status,
                    exception,
                    status,
                    details,
                    false);
        } catch (RestClientException exception) {
            boolean timeout = containsTimeoutCause(exception);
            throw new QdrantClientException(
                    "Failed to " + operation
                            + (timeout ? ": Qdrant request timed out" : ""),
                    exception,
                    null,
                    null,
                    timeout);
        }
    }

    private static String sanitizeResponseDetails(String responseBody) {
        if (!StringUtils.hasText(responseBody)) {
            return null;
        }
        String sanitized = responseBody
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\t', ' ')
                .replaceAll("\\p{Cntrl}", " ")
                .replaceAll("\\s+", " ")
                .strip();
        int maximumCharacters = 512;
        if (sanitized.length() > maximumCharacters) {
            return sanitized.substring(0, maximumCharacters) + "...";
        }
        return sanitized;
    }

    private static boolean containsTimeoutCause(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.net.http.HttpTimeoutException
                    || cause instanceof java.net.SocketTimeoutException
                    || (cause.getMessage() != null
                            && cause.getMessage().toLowerCase(java.util.Locale.ROOT)
                                    .contains("timed out"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasHttpStatus(Throwable exception, int status) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof RestClientResponseException responseException
                    && responseException.getStatusCode().value() == status) {
                return true;
            }
        }
        return false;
    }

    private void validateVector(List<Double> vector) {
        if (vector == null
                || vector.size() != properties.getVectorSize()
                || vector.stream().anyMatch(value -> value == null || !Double.isFinite(value))) {
            throw new IllegalArgumentException(
                    "Vector must contain " + properties.getVectorSize() + " finite values");
        }
    }

    private void validateDocumentChunk(QdrantDocumentChunk chunk) {
        if (chunk == null
                || chunk.pointId() == null
                || chunk.documentId() == null
                || !StringUtils.hasText(chunk.fileName())
                || !StringUtils.hasText(chunk.contentType())
                || chunk.chunkIndex() < 0
                || !StringUtils.hasText(chunk.text())) {
            throw new IllegalArgumentException("Document chunk metadata is invalid");
        }
        validateVector(chunk.vector());
    }

    private static Map<?, ?> mapField(Map<?, ?> parent, String key) {
        return asMap(parent.get(key));
    }

    private static Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> map ? map : null;
    }

    private static String stringField(Map<?, ?> map, String key) {
        Object value = map.get(key);
        return value instanceof String text ? text : "";
    }

    private static Number numberField(Map<?, ?> map, String key, Number defaultValue) {
        Object value = map.get(key);
        return value instanceof Number number ? number : defaultValue;
    }

    private static void validateCustomerId(Long customerId) {
        if (customerId == null || customerId <= 0) {
            throw new IllegalArgumentException("A positive customer ID is required");
        }
    }
}
