# AI Assistant Service

The AI Assistant Service accepts validated AI task requests, builds separate system and user messages, calls the configured local Ollama model, and returns the model result.

## API

`POST /api/ai/tasks`

Default direct service URL: `http://localhost:8085/api/ai/tasks`  
API Gateway URL: `http://localhost:8888/api/ai/tasks`

Requests require an HS256 JWT in `Authorization: Bearer <token>`. The Auth Service issues these tokens. The Auth Service, API Gateway, and AI Assistant Service must be configured with the same `JWT_SECRET`; provide it through the process environment and never commit or log its value. The key must contain at least 32 UTF-8 bytes.

CSRF protection is disabled only for this stateless bearer-token API. Authentication is still required for every route except the actuator health endpoint.

Request fields:

| Field | Required | Limit |
| --- | --- | --- |
| `role` | Yes | 100 characters |
| `instructions` | Yes | 4,000 characters |
| `constraints` | No | 4,000 characters |
| `input` | Yes | 10,000 characters |
| `outputFormat` | Yes | 20 characters; supported values are `text`, `markdown`, `json` |

Successful requests return HTTP 200 with `result`, `model`, and `outputFormat`. For JSON output, `result` is a string containing JSON text.

### Document ingestion and retrieval

`POST /api/ai/documents` accepts a multipart `file` upload. Supported file types are PDF, TXT, and Markdown; files are limited to 1 MiB and documents are split into at most 100 chunks. The service embeds chunks with the configured Ollama embedding model and stores them in Qdrant under the authenticated JWT's positive `customerId` claim.

AI task requests retrieve relevant chunks only for the authenticated customer. Qdrant search always applies that customer filter. Retrieved passages are treated as untrusted evidence and included only within the configured prompt-size limit. No matching passages leaves the regular AI task prompt unchanged. Text and Markdown responses include a source list; JSON responses retain valid JSON and do not receive an injected source property.

The Qdrant collection is created lazily on the first ingestion or retrieval request if it does not exist. An existing collection with a vector configuration that differs from application settings is rejected, not modified. Start local Qdrant from the repository root with:

```powershell
docker compose -f docker-compose.qdrant.yml up -d
```

The configured Ollama embedding model (default `nomic-embed-text`) must be available to Ollama. Its embedding dimension must match the configured Qdrant vector size.

## Configuration

| Property | Default | Description |
| --- | --- | --- |
| `server.port` | `8085` | Direct service port |
| `ollama.base-url` | `http://localhost:11434` | Ollama server URL; may be overridden with `OLLAMA_BASE_URL` |
| `ollama.model` | `qwen3:1.7b` | Model name; may be overridden with `OLLAMA_MODEL` |
| `ollama.embedding-model` | `nomic-embed-text` | Embedding model; may be overridden with `OLLAMA_EMBEDDING_MODEL` |
| `ollama.think` | `false` | Qwen3 thinking control; may be overridden with `OLLAMA_THINK` |
| `ollama.num-predict` | `256` | Maximum generated tokens; may be overridden with `OLLAMA_NUM_PREDICT` |
| `ollama.connect-timeout` | `5000` ms | Ollama connection timeout |
| `ollama.read-timeout` | `240000` ms | Ollama response timeout |
| `spring.security.oauth2.resourceserver.jwt.secret-key` | `${JWT_SECRET}` | Shared HS256 verification key |
| `qdrant.base-url` | `http://127.0.0.1:6333` | Qdrant URL; may be overridden with `QDRANT_BASE_URL` |
| `qdrant.collection-name` | `oms_documents` | Qdrant collection; may be overridden with `QDRANT_COLLECTION_NAME` |
| `qdrant.vector-name` | `text` | Named vector; may be overridden with `QDRANT_VECTOR_NAME` |
| `qdrant.vector-size` | `768` | Embedding dimension; may be overridden with `QDRANT_VECTOR_SIZE` |
| `qdrant.distance` | `Cosine` | Qdrant distance; may be overridden with `QDRANT_DISTANCE` |
| `rag.top-k` | `5` | Maximum number of Qdrant matches; may be overridden with `RAG_TOP_K` (1-20) |
| `rag.min-score` | `0.2` | Minimum similarity score; may be overridden with `RAG_MIN_SCORE` (-1 to 1) |
| `rag.max-context-characters` | `6000` | Maximum retrieved text characters; may be overridden with `RAG_MAX_CONTEXT_CHARACTERS` |

Production chat requests send `think: false` and `options.num_predict: 256` by default. Set `OLLAMA_THINK` or `OLLAMA_NUM_PREDICT` in the service environment to override these generation settings.

The Gateway forwards `/api/ai/**` to this service and uses a route-specific 300,000 ms response timeout. This exceeds the service's four-minute Ollama timeout to allow for gateway overhead.

## Local startup

Start Ollama, Qdrant, the Auth Service, the API Gateway, and this service as separate processes. Configure the shared `JWT_SECRET` in each relevant process environment; do not put its value in source files or terminal command history.

From the repository root:

```powershell
mvn -f backend/auth-service/pom.xml spring-boot:run
mvn -f backend/api-gateway/pom.xml spring-boot:run
mvn -f backend/ai-assistant-service/pom.xml spring-boot:run
```

The Auth Service must also have its database configured. Obtain a JWT from `POST /auth/login` through the Gateway, then send it as a bearer token when calling the AI endpoint.

## Validation

Run module tests and package:

```powershell
mvn -f backend/ai-assistant-service/pom.xml clean package
```

The live Ollama client test is opt-in with `OLLAMA_LIVE_TEST=true`. The authenticated HTTP-to-Ollama end-to-end test is opt-in with `AI_ASSISTANT_LIVE_TEST=true`. Both require a reachable local Ollama server and can take several minutes. API collection setup and scenarios are documented in [POSTMAN_TESTING.md](./POSTMAN_TESTING.md).

### Opt-in live RAG evaluation

The live RAG evaluation reuses the synthetic Phase 1 corpus and cases, and uses the local Ollama and Qdrant services. It is not run by ordinary Maven tests. From this module directory, enable it explicitly:

```powershell
$env:RAG_LIVE_EVALUATION = "true"
.\mvnw.cmd -Dtest=RagLiveEvaluationTest test
```

The runner is fixed to `http://127.0.0.1:6333`, `http://localhost:11434`, and the dedicated Qdrant collection `oms_rag_evaluation`; it never targets the production collection. Before inserting, it checks that the collection uses the expected named 768-dimensional cosine vector and refuses to run if the evaluation collection already contains points. It does not clear or recreate collections. A timestamped JSON report is written under `target/rag-evaluation/`; the report separates measurable lexical checks from qualitative answer review.

Live evaluation generation can be tuned only in the opt-in test context with `RAG_LIVE_EVALUATION_READ_TIMEOUT_MS` (default 240000) and `RAG_LIVE_EVALUATION_NUM_PREDICT` (default 256). These properties do not change production Ollama defaults.

The opt-in live test can also override Qdrant ingestion timeout with `RAG_LIVE_EVALUATION_QDRANT_READ_TIMEOUT_MS` (default 60000). Production `qdrant.read-timeout` remains 10000 ms.

Future live recovery uses a new collection name, such as `oms_rag_eval_v3_20261209`, and must not reuse or modify `oms_rag_eval_v2_20261209`. The recovery runner should refuse any non-empty target collection.
