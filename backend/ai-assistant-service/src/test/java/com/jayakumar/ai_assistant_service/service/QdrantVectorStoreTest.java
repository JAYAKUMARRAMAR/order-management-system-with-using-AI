package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.UUID;

import com.jayakumar.ai_assistant_service.config.QdrantProperties;
import com.jayakumar.ai_assistant_service.dto.QdrantCollectionInfo;
import com.jayakumar.ai_assistant_service.dto.QdrantDocumentChunk;
import com.jayakumar.ai_assistant_service.dto.QdrantSearchResult;
import com.jayakumar.ai_assistant_service.exception.QdrantClientException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.test.web.client.response.MockRestResponseCreators;

class QdrantVectorStoreTest {

    private static final String BASE_URL = "http://127.0.0.1:6333";
    private static final String COLLECTION = "oms_documents";
    private static final int VECTOR_SIZE = 3;

    @Test
    void readsAndVerifiesNamedCollectionConfiguration() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION))
                .andExpect(method(GET))
                .andRespond(withSuccess("""
                        {
                          "result": {
                            "status": "green",
                            "config": {
                              "params": {
                                "vectors": {
                                  "text": {
                                    "size": 3,
                                    "distance": "Cosine"
                                  }
                                }
                              }
                            }
                          },
                          "status": "ok"
                        }
                        """, MediaType.APPLICATION_JSON));

        assertEquals(
                new QdrantCollectionInfo(COLLECTION, "green", "text", 3, "Cosine"),
                store.verifyCollection());
        server.verify();
    }

    @Test
    void rejectsCollectionWithMismatchedVectorSize() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION))
                .andRespond(withSuccess("""
                        {
                          "result": {
                            "status": "green",
                            "config": {
                              "params": {
                                "vectors": {
                                  "text": {
                                    "size": 768,
                                    "distance": "Cosine"
                                  }
                                }
                              }
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThrows(QdrantClientException.class, store::verifyCollection);
        server.verify();
    }

    @Test
    void createsMissingNamedCollectionAndCustomerIndexOnce() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION))
                .andExpect(method(GET))
                .andRespond(MockRestResponseCreators.withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION))
                .andExpect(method(PUT))
                .andExpect(content().json("""
                        {
                          "vectors": {
                            "text": {
                              "size": 3,
                              "distance": "Cosine"
                            }
                          }
                        }
                        """))
                .andRespond(withSuccess(
                        "{\"result\":true,\"status\":\"ok\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION))
                .andExpect(method(GET))
                .andRespond(withSuccess("""
                        {
                          "result": {
                            "status": "green",
                            "config": {
                              "params": {
                                "vectors": {
                                  "text": {
                                    "size": 3,
                                    "distance": "Cosine"
                                  }
                                }
                              }
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION + "/index"))
                .andExpect(method(PUT))
                .andExpect(content().json("""
                        {
                          "field_name": "customer_id",
                          "field_schema": "integer"
                        }
                        """))
                .andRespond(withSuccess(
                        "{\"result\":\"created\",\"status\":\"ok\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION + "/index"))
                .andExpect(method(PUT))
                .andExpect(content().json("""
                        {
                          "field_name": "version_status",
                          "field_schema": "keyword"
                        }
                        """))
                .andRespond(withSuccess(
                        "{\"result\":\"created\",\"status\":\"ok\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION + "/index"))
                .andExpect(method(PUT))
                .andExpect(content().json("""
                        {
                          "field_name": "document_status",
                          "field_schema": "keyword"
                        }
                        """))
                .andRespond(withSuccess(
                        "{\"result\":\"created\",\"status\":\"ok\"}",
                        MediaType.APPLICATION_JSON));

        store.ensureCollection();
        store.ensureCollection();
        server.verify();
    }

    @Test
    void upsertsNamedVectorWithServerGeneratedCustomerPayload() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());
        UUID pointId = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

        server.expect(requestTo(
                        BASE_URL + "/collections/" + COLLECTION + "/points?wait=true"))
                .andExpect(method(PUT))
                .andExpect(content().json("""
                        {
                          "points": [{
                            "id": "6ba7b810-9dad-11d1-80b4-00c04fd430c8",
                            "vector": {"text": [0.1, 0.2, 0.3]},
                            "payload": {"customer_id": 42}
                          }]
                        }
                        """))
                .andRespond(withSuccess("""
                        {"result":{"status":"completed"},"status":"ok"}
                        """, MediaType.APPLICATION_JSON));

        store.upsert(pointId, List.of(0.1, 0.2, 0.3), 42L);
        server.verify();
    }

    @Test
    void batchUpsertsDocumentChunksWithCustomerAndDocumentMetadata() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());
        UUID pointId = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
        UUID documentId = UUID.fromString("6ba7b811-9dad-11d1-80b4-00c04fd430c8");

        server.expect(requestTo(
                        BASE_URL + "/collections/" + COLLECTION + "/points?wait=true"))
                .andExpect(method(PUT))
                .andExpect(content().json("""
                        {
                          "points": [{
                            "id": "6ba7b810-9dad-11d1-80b4-00c04fd430c8",
                            "vector": {"text": [0.1, 0.2, 0.3]},
                            "payload": {
                              "customer_id": 42,
                              "document_id": "6ba7b811-9dad-11d1-80b4-00c04fd430c8",
                              "file_name": "guide.txt",
                              "content_type": "text/plain",
                              "chunk_index": 0,
                              "text": "first chunk"
                            }
                          }]
                        }
                        """))
                .andRespond(withSuccess("""
                        {"result":{"status":"completed"},"status":"ok"}
                        """, MediaType.APPLICATION_JSON));

        store.upsertDocumentChunks(
                List.of(new QdrantDocumentChunk(
                        pointId,
                        documentId,
                        List.of(0.1, 0.2, 0.3),
                        "guide.txt",
                        "text/plain",
                        0,
                        "first chunk")),
                42L);
        server.verify();
    }

    @Test
    void searchesWithMandatoryCustomerFilter() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(
                        BASE_URL + "/collections/" + COLLECTION + "/points/query"))
                .andExpect(method(POST))
                .andExpect(content().json("""
                        {
                          "query": [0.1, 0.2, 0.3],
                          "using": "text",
                          "filter": {
                            "must": [{
                              "key": "customer_id",
                              "match": {"value": 42}
                            }]
                          },
                          "limit": 5,
                          "with_payload": [
                            "document_id",
                            "file_name",
                            "content_type",
                            "chunk_index",
                            "text",
                            "version_status",
                            "document_status"
                          ],
                          "with_vector": false
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "result": {
                            "points": [
                              {
                                "id":"6ba7b810-9dad-11d1-80b4-00c04fd430c8",
                                "score":0.91,
                                "payload": {
                                  "document_id":"6ba7b811-9dad-11d1-80b4-00c04fd430c8",
                                  "file_name":"guide.txt",
                                  "content_type":"text/plain",
                                  "chunk_index":0,
                                  "text":"Relevant evidence"
                                }
                              }
                            ]
                          },
                          "status": "ok"
                        }
                        """, MediaType.APPLICATION_JSON));

        assertEquals(
                List.of(new QdrantSearchResult(
                        "6ba7b810-9dad-11d1-80b4-00c04fd430c8",
                        0.91,
                        "6ba7b811-9dad-11d1-80b4-00c04fd430c8",
                        "guide.txt",
                        "text/plain",
                        0,
                        "Relevant evidence")),
                store.search(List.of(0.1, 0.2, 0.3), 42L, 5));
        server.verify();
    }

    @Test
    void currentOnlySearchExcludesArchivedAndSupersededWithCustomerFilter() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION + "/points/query"))
                .andExpect(method(POST))
                .andExpect(content().json("""
                        {
                          "query": [0.1, 0.2, 0.3],
                          "using": "text",
                          "filter": {
                            "must": [{
                              "key": "customer_id",
                              "match": {"value": 42}
                            }],
                            "must_not": [
                              {"key":"version_status","match":{"value":"archived"}},
                              {"key":"version_status","match":{"value":"superseded"}},
                              {"key":"document_status","match":{"value":"archived"}},
                              {"key":"document_status","match":{"value":"superseded"}}
                            ]
                          },
                          "limit": 5,
                          "with_payload": [
                            "document_id", "file_name", "content_type",
                            "chunk_index", "text", "version_status", "document_status"
                          ],
                          "with_vector": false
                        }
                        """))
                .andRespond(withSuccess(
                        "{\"result\":{\"points\":[]},\"status\":\"ok\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals(
                List.of(),
                store.search(List.of(0.1, 0.2, 0.3), 42L, 5, true));
        server.verify();
    }

    @Test
    void diagnosticSearchKeepsCustomerFilterAndMissingStatusCompatibility() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(BASE_URL + "/collections/" + COLLECTION + "/points/query"))
                .andExpect(method(POST))
                .andExpect(content().json("""
                        {
                          "query":[0.1,0.2,0.3],
                          "using":"text",
                          "filter":{"must":[{"key":"customer_id","match":{"value":42}}]},
                          "limit":5,
                          "with_payload":[
                            "document_id","file_name","content_type",
                            "chunk_index","text","version_status","document_status"
                          ],
                          "with_vector":false
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "result":{"points":[{
                            "id":"6ba7b810-9dad-11d1-80b4-00c04fd430c8",
                            "score":0.91,
                            "payload":{
                              "document_id":"6ba7b811-9dad-11d1-80b4-00c04fd430c8",
                              "file_name":"legacy.txt",
                              "content_type":"text/plain",
                              "chunk_index":0,
                              "text":"Legacy evidence without status metadata"
                            }
                          }]},
                          "status":"ok"
                        }
                        """, MediaType.APPLICATION_JSON));

        QdrantSearchResult result = store.search(
                List.of(0.1, 0.2, 0.3),
                42L,
                5,
                false).getFirst();
        assertEquals(null, result.versionStatus());
        assertEquals(null, result.documentStatus());
        server.verify();
    }

    @Test
    void batchUpsertPersistsOptionalStatusPayloadFields() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(
                        BASE_URL + "/collections/" + COLLECTION + "/points?wait=true"))
                .andExpect(method(PUT))
                .andExpect(content().json("""
                        {
                          "points":[{
                            "id":"6ba7b810-9dad-11d1-80b4-00c04fd430c8",
                            "vector":{"text":[0.1,0.2,0.3]},
                            "payload":{
                              "customer_id":42,
                              "document_id":"6ba7b811-9dad-11d1-80b4-00c04fd430c8",
                              "file_name":"archived.txt",
                              "content_type":"text/plain",
                              "chunk_index":0,
                              "text":"Archived evidence",
                              "version_status":"archived",
                              "document_status":"superseded"
                            }
                          }]
                        }
                        """))
                .andRespond(withSuccess(
                        "{\"result\":{\"status\":\"completed\"},\"status\":\"ok\"}",
                        MediaType.APPLICATION_JSON));

        store.upsertDocumentChunks(
                List.of(new QdrantDocumentChunk(
                        UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8"),
                        UUID.fromString("6ba7b811-9dad-11d1-80b4-00c04fd430c8"),
                        List.of(0.1, 0.2, 0.3),
                        "archived.txt",
                        "text/plain",
                        0,
                        "Archived evidence",
                        "archived",
                        "superseded")),
                42L);
        server.verify();
    }

    @Test
    void rejectsInvalidCustomerIdsAndVectorsBeforeSendingRequests() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        assertThrows(
                IllegalArgumentException.class,
                () -> store.search(List.of(0.1, 0.2, 0.3), null, 5));
        assertThrows(
                IllegalArgumentException.class,
                () -> store.search(List.of(0.1, 0.2, 0.3), 0L, 5));
        assertThrows(
                IllegalArgumentException.class,
                () -> store.upsert(UUID.randomUUID(), List.of(0.1, 0.2), 42L));
        assertThrows(
                IllegalArgumentException.class,
                () -> store.upsert(UUID.randomUUID(), List.of(0.1, Double.NaN, 0.3), 42L));
        server.verify();
    }

    @Test
    void capturesHttpStatusAndSanitizedResponseDetails() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        QdrantVectorStore store = store(builder.build(), properties());

        server.expect(requestTo(
                        BASE_URL + "/collections/" + COLLECTION + "/points?wait=true"))
                .andExpect(method(PUT))
                .andRespond(MockRestResponseCreators.withStatus(HttpStatus.UNPROCESSABLE_ENTITY)
                        .body("{\"status\":{\"error\":\"invalid\\n vector\"}}")
                        .contentType(MediaType.APPLICATION_JSON));

        QdrantClientException exception = assertThrows(
                QdrantClientException.class,
                () -> store.upsert(
                        UUID.randomUUID(),
                        List.of(0.1, 0.2, 0.3),
                        42L));

        assertEquals(Integer.valueOf(422), exception.getHttpStatus());
        assertEquals(false, exception.isTimeout());
        assertTrue(exception.getResponseDetails().contains("invalid"));
        server.verify();
    }

    private static QdrantVectorStore store(
            RestClient restClient,
            QdrantProperties properties) {
        return new QdrantVectorStore(restClient, properties);
    }

    private static QdrantProperties properties() {
        QdrantProperties properties = new QdrantProperties();
        properties.setBaseUrl(BASE_URL);
        properties.setCollectionName(COLLECTION);
        properties.setVectorName("text");
        properties.setVectorSize(VECTOR_SIZE);
        properties.setDistance("Cosine");
        return properties;
    }
}
