# 项目规划与问答助手

基于企业知识库 RAG 二次开发的 AI Agent 平台，面向秋招项目准备、岗位 JD 分析、项目推荐、项目资料问答和简历表达优化等场景。

项目在原企业问答知识库能力之上，扩展了多 Agent 编排、Query Rewrite、知识切片、混合检索、LLM 重排、ReAct 推理轨迹、工具治理、幂等重试补偿、JWT 鉴权和用户/LLM 双维度限流。

## 核心能力

- 项目规划 Agent：根据岗位 JD、个人背景和准备周期生成项目学习与准备方案。
- 项目资料问答：围绕入库的项目文档、代码说明和知识库资料进行问答。
- 混合检索：向量检索 Top10 + PostgreSQL 全文/关键词检索 Top10，再由 LLM 重排为 Top10。
- Query Rewrite：检索前对用户问题进行语义改写，提高召回质量。
- 知识切片与 Embedding：入库和查询复用同一 embedding 模型，避免向量空间不一致。
- ReAct Trace：关键 Agent 输出 thought/action/actionInput/observation，便于前端展示和问题排查。
- 工具治理：统一工具 schema、权限元数据、风险等级、成本等级、重试策略、补偿策略和调用日志。
- 可靠写操作：支持 operationId、idempotencyKey、请求指纹、重试、补偿和 dead-letter。
- 安全治理：JWT/API Key 鉴权、RBAC、用户限流、套餐配额、LLM RPM/TPM 限流和模型 fallback。

## 技术栈

- Backend：Spring Boot、Spring AI、MyBatis-Plus、Flyway
- Database：MySQL、PostgreSQL、pgvector
- Retrieval：RAG、Hybrid Search、Query Rewrite、LLM Rerank
- Agent：Multi-Agent、ReAct、Tool Calling、MCP Adapter
- Governance：JWT、API Key、Rate Limit、Idempotency、Retry、Compensation、Observability
- Frontend：Vue 3、TypeScript、Element Plus、Vite
- Infra：Docker Compose、Redis、RabbitMQ、Prometheus、Grafana、Loki、Tempo

## 架构概览

```mermaid
flowchart TD
    A["前端 / API Client"] --> B["JWT / API Key 鉴权"]
    B --> C["用户限流与套餐配额"]
    C --> D["Agent 编排层"]
    D --> E["Query Rewrite"]
    D --> F["工具 Harness"]
    D --> G["项目规划多 Agent"]

    E --> H["混合检索"]
    H --> I["PostgreSQL 全文检索"]
    H --> J["pgvector 向量检索"]
    H --> K["LLM Rerank"]

    F --> L["ActionSchemaRegistry"]
    L --> M["内置 RAG 工具"]
    L --> N["Workspace 工具"]
    L --> O["MCP 工具适配"]

    F --> P["幂等 / 重试 / 补偿"]
    F --> Q["工具日志 / Trace / Metrics"]

    G --> R["JD 分析"]
    G --> S["项目检索"]
    G --> T["项目阅读"]
    G --> U["项目评估"]
    G --> V["学习计划"]
    G --> W["简历表达"]
```

## 数据库边界

MySQL 负责业务状态：

- 用户、租户、权限、API Key、JWT refresh token
- 会话、记忆、工作流状态
- Agent 任务、项目元数据、工具调用记录
- 幂等操作记录、治理日志、成本统计

PostgreSQL + pgvector 负责检索证据：

- 知识文档切片
- 项目资料切片
- embedding 向量
- 全文检索索引
- 检索候选证据

## 快速启动

复制环境变量模板：

```bash
cp .env.example .env
```

填写必要配置：

```bash
OPENAI_API_KEY=your_api_key
APP_JWT_SECRET=replace_with_32_bytes_min_secret
DB_PASSWORD=your_mysql_password
APP_PGVECTOR_PASSWORD=your_postgres_password
```

启动依赖服务：

```bash
docker compose up -d mysql redis rabbitmq postgres
```

启动后端：

```bash
mvn spring-boot:run
```

启动前端：

```bash
cd frontend
npm install
npm run dev
```

## 主要接口

- `POST /ai/job-projects/plan`：生成项目规划方案。
- `POST /ai/job-projects/qa`：围绕项目资料进行问答。
- `POST /ai/react/chat`：普通 ReAct 问答。
- `POST /ai/react/stream`：流式 ReAct 问答。
- `POST /ai/ingestion/jobs`：提交知识入库任务。
- `GET /ai/harness/actions`：查看可用工具 schema。

## GitHub 上传前注意

不要提交真实密钥、证书或本地运行数据。以下内容已在 `.gitignore` 中忽略：

- `.env`
- `.env.*`
- `*.pem`
- `*.key`
- `logs/`
- `reports/`
- `.runtime/`
- `target/`
- `frontend/node_modules/`
- `frontend/dist/`

如果 `.env.local` 曾经写入真实 API Key，请在上传前重新生成并轮换该 Key。

## 项目定位

本项目可以作为两个方向展示：

- 项目规划与问答助手：突出 JD 分析、项目推荐、学习计划、简历表达和项目资料问答。
- 企业知识库增强型多 Agent 问答平台：突出企业 RAG、多 Agent、工具治理、可靠执行和安全限流。
