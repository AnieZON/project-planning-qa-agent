# Job Project Learning Agent

This module turns the original enterprise Q&A knowledge base into a job-project learning planner.

## Pipeline

1. `JDAnalyzerAgent` extracts target roles, job profile, and required technologies.
2. `SkillGapAgent` compares the JD requirements with the user's current skills.
3. `ProjectSearchAgent` runs project-document hybrid retrieval and fallback candidate discovery.
4. `ProjectReaderAgent` reads selected GitHub project files, chunks them, and stores them for retrieval.
5. `ProjectEvaluatorAgent` scores and reranks projects, then returns the front-end requested top N.
6. `LearningPlannerAgent` generates a week-by-week learning plan.
7. `ResumeWriterAgent` drafts resume bullets and interview talking points.

## Project Document Retrieval

Project documents use one PostgreSQL + pgvector connection.

- Vector retrieval: Spring AI `VectorStore` writes embeddings into `APP_PGVECTOR_TABLE`.
- Keyword retrieval: `job_project_document_chunks` stores chunk text and a PostgreSQL `tsvector`.
- Query path: query rewrite -> pgvector top 10 + keyword top 10 -> LLM rerank top 10 -> project top N.
- Embedding consistency: ingestion and query both go through the same `VectorStore` bean and embedding model.

PostgreSQL initialization scripts:

- `src/main/resources/db/vendor/postgresql/V3__pgvector_formal_schema.sql`
- `src/main/resources/db/vendor/postgresql/V8__pgvector_hnsw_index.sql`
- `src/main/resources/db/vendor/postgresql/V9__pgvector_tenant_index.sql`
- `src/main/resources/db/vendor/postgresql/V19__job_project_document_chunks.sql`
- `src/main/resources/db/vendor/postgresql/V20__knowledge_document_chunks.sql`

## MySQL vs PostgreSQL Boundary

MySQL is the business state store:

- ingestion jobs and retry state
- chat/session state
- agent workflow task/step/event records
- project metadata in `job_agent_project`
- memory metadata and lifecycle rows

PostgreSQL + pgvector is the retrieval evidence store:

- vector embeddings in `APP_PGVECTOR_TABLE`
- PDF/knowledge text chunks in `knowledge_document_chunks`
- GitHub project text chunks in `job_project_document_chunks`
- PostgreSQL full-text indexes for keyword/BM25-style retrieval

Ingestion writes metadata and task state to MySQL, then writes searchable content to PostgreSQL. Retrieval reads evidence from PostgreSQL and uses MySQL only to enrich business metadata.

## ReAct Trace

The job-planning workflow remains deterministic at the outer level, but the three project-specific agents now expose local ReAct-style traces:

- `ProjectSearchAgent`: `hybrid_project_search -> fallback_source_merge -> finish`
- `ProjectReaderAgent`: `merge_recalled_projects -> read_project_files -> ingest_project_chunks -> enrich_project_understanding -> finish`
- `ProjectEvaluatorAgent`: `score_projects -> llm_rerank_projects -> update_hot_cache -> finish`

Each trace step includes `thought`, `action`, `actionInput`, and `observation`. The frontend flattens these into the normal Agent execution timeline.

## Required Environment

```env
APP_VECTOR_STORE_BACKEND=pgvector
APP_REQUIRE_PGVECTOR=true
APP_PGVECTOR_URL=jdbc:postgresql://localhost:5432/iqk_platform
APP_PGVECTOR_USERNAME=postgres
APP_PGVECTOR_PASSWORD=postgres
APP_PGVECTOR_SCHEMA=public
APP_PGVECTOR_DIMENSIONS=1024
APP_PGVECTOR_TABLE=ai_knowledge_chunks
```

The default embedding model is configured in `spring.ai.openai.embedding.options`. Keep `APP_PGVECTOR_DIMENSIONS` aligned with that embedding model.

## Demo Entry

Use the frontend job-plan dialog or command:

```text
/jobplan 后端开发; AI 应用开发 | Java, Spring AI, MySQL, Redis, Docker, RAG, Agent | 2 | 8
```

The third field controls `desiredProjectCount`, so the final result is reranked again to the requested top N.

## Tool Contract And Governance

Agent tools are managed through the existing harness rather than being called directly from planning code.

- Unified contract: `ActionSchema` now exposes tool name, description, parameter schema, output schema, error schema, sensitive fields, permission metadata, version, risk level, cost level, idempotency, parallelism, enabled flag, rollout percentage, timeout and domains.
- Parameter design: `ActionParameterSchema` uses self-explanatory parameter names such as `path`, `query`, `command`, `studentName`, and `contactInfo`. Required and optional parameters are separated in schema, and constrained fields such as `sorts` use explicit enum values.
- Output contract: `AgentObservation` normalizes status to `success`, `error`, `empty`, or `partial`. Non-map payloads are returned under `result`, and errors include structured `type`, `code`, `message`, and `retryable`.
- Registration and discovery: `ActionSchemaRegistry` registers default built-in, MCP and workspace tools, then overlays configured descriptors from `app.agent-harness.tools`. `GET /ai/harness/actions` lists all contracts, and `GET /ai/harness/actions/{action}` returns a single tool contract.
- Runtime decoupling: Agents call `AgentHarnessService`; the service routes to `AgentRuntime` implementations by abstract `supports(action)` and `execute(action)` methods.
- Metadata-driven selection: schema metadata exposes risk, cost, idempotency, parallelism, timeout, domains, trusted-runtime requirement and rollout state for planner or scheduler use.
- Observability and governance: `AgentHarnessService` records Micrometer metrics `agent.tool.invocation.latency` and `agent.tool.invocation.count`; `HarnessEventRecorder` writes workflow events; `AgentToolGovernanceRecorder` writes MySQL invocation rows into `agent_tool_invocation_log`.

MySQL migration `V19__agent_tool_governance.sql` adds the governance tables. PostgreSQL remains dedicated to retrieval evidence and pgvector storage.

## Idempotency, Retry And Compensation

Agent write tools now use an operation-level idempotency gate before runtime execution.

- Idempotency key: `AgentAction` carries optional `operationId` and `idempotencyKey`. If omitted, `AgentToolOperationService` derives a deterministic key from tenant, task, step, action and normalized action input.
- Request fingerprint: action input is normalized with sorted map keys, then hashed. Reusing the same idempotency key with different parameters returns `idempotency_key_conflict`.
- Deduplication table: MySQL migration `V20__agent_tool_operation_idempotency.sql` adds `agent_tool_operation`, with a tenant-scoped unique key on `(tenant_id, idempotency_key)`.
- Completed replay: when an operation is already `COMPLETED`, the stored `AgentObservation` is returned and the runtime is not called again.
- In-flight guard: operations already `RUNNING` or `PENDING` return a structured `partial` observation instead of duplicating the external write.
- Retry: retryable failures move to `RETRY` with `next_retry_at` calculated using exponential backoff plus jitter. `AgentToolRetryWorker` scans due retries and replays the same operation id and idempotency key.
- Compensation: exhausted or deterministic failures move to `COMPENSATING` when schema declares a compensation action; otherwise they move to `DEAD_LETTER`. `AgentToolCompensationWorker` executes compensation actions and marks operations `ROLLED_BACK` or `DEAD_LETTER`.

The current framework supports compensation orchestration. Each concrete write tool still needs a real reverse action before it should be marked safely compensable.

## Rate Limits And Quotas

Authentication remains JWT/API-key based. JWT tokens can carry a `plan` claim such as `free`, `pro`, or `enterprise`; when the claim is missing, the system falls back to role-derived plans (`PRO`, `ENTERPRISE`) and then to `free`.

User-level protection runs in `RateLimitFilter` after authentication:

- Sliding window request frequency: default `10 req/min/user`.
- User concurrency: default `3` concurrent requests per user.
- Daily and monthly quotas: configured by `app.rate-limit.plans.{plan}.daily-requests` and `monthly-requests`.

LLM downstream protection runs by model:

- RPM: `ModelRouter` consumes one model request token when selecting a model. If the selected model is over limit, it follows the configured fallback profile chain.
- TPM: `TenantCostService.assertBudget` consumes input tokens before the call, and `recordUsage` consumes actual output tokens after the call.
- Model limits are configured with `app.llm-rate-limit.models.{model}.rpm` and `tpm`; defaults apply when a model has no explicit entry.

The current counters are in-process. For multi-instance deployment, move the sliding windows, semaphores and token buckets to Redis or another shared limiter backend.
