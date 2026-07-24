# Job Project Learning Agent 二开大纲

本文档用于记录 Project Planning QA Agent 二次开发的整体功能拆分。每个功能只写大致描述，具体需求和实现约束放到 `planning/features/` 目录下的独立文档中。

## 1. 前端结构化输入面板

通过聊天输入框旁边的 `+` 入口打开岗位项目学习规划面板，支持填写目标方向、学习周期、偏好技术栈、当前基础和多个岗位 JD。

详细说明：[frontend-job-input-panel.md](features/frontend-job-input-panel.md)

## 2. 多 Agent 工作流

采用 `1 个 Orchestrator + 7 个专业 Agent` 的固定工作流，完成 JD 分析、能力差距分析、项目检索、项目阅读、项目评分、学习计划和简历表达生成。

详细说明：[multi-agent-workflow.md](features/multi-agent-workflow.md)

## 3. 三层项目召回

项目查找优先级为 `Redis 热点缓存 -> MySQL 本地项目库 -> GitHub 外部检索`，兼顾高并发性能、历史项目复用和新项目发现。

详细说明：[project-retrieval-pipeline.md](features/project-retrieval-pipeline.md)

## 4. GitHub 项目文档解析

读取候选项目的 README、docs、pom.xml、requirements.txt、pyproject.toml、package.json、docker-compose.yml 等文件，提取项目摘要、技术栈、部署方式和学习价值。

详细说明：[project-document-reader.md](features/project-document-reader.md)

## 5. 项目文档 RAG

将项目 README/docs 切块、向量化并写入 VectorStore，在生成学习计划和回答项目细节问题时，通过 RAG 检索项目文档上下文。

详细说明：[project-rag-flow.md](features/project-rag-flow.md)

## 6. 项目评分与推荐

对候选项目按 JD 技术栈覆盖率、个人能力补齐价值、工程完整度、文档质量、部署可行性、二开空间和两个月可学完程度进行综合评分，最终推荐 2 个项目。

详细说明：[project-evaluation-ranking.md](features/project-evaluation-ranking.md)

## 7. 两个月学习计划生成

采用“主项目深挖 + 副项目补充”的节奏，为两个项目生成 8 周学习路线、源码阅读顺序、实践任务、验收标准和简历沉淀。

详细说明：[learning-plan-generation.md](features/learning-plan-generation.md)

## 8. Redis 热点项目缓存

基于项目搜索命中、详情查看、推荐次数和加入学习计划等行为计算热度分，高于阈值进入 Redis，低于冷却阈值后标记并定时清理。

详细说明：[redis-hot-project-cache.md](features/redis-hot-project-cache.md)

## 9. 本地项目库与结果持久化

将检索和分析过的项目沉淀到 MySQL，保存项目名称、链接、技术栈、摘要、README 摘要、匹配岗位、评分结果和学习计划，形成可复用的项目知识库。

详细说明：[local-project-database.md](features/local-project-database.md)

## 10. 项目级问答能力

在推荐项目或用户手动输入 GitHub 项目后，系统应支持围绕指定项目进行持续问答。问答时优先基于该项目的 README/docs/配置文件等项目文档进行 RAG 检索，并通过 projectId 做文档隔离，避免不同项目内容混淆。

详细说明：[project-specific-qa.md](features/project-specific-qa.md)

## 11. MVP 实现顺序

建议第一版按以下顺序实现：

- [x] 1. 前端结构化输入面板
- [x] 2. 后端请求 VO 和基础 Controller
- [x] 3. 固定多 Agent 工作流骨架
- [x] 4. JD 分析和能力差距分析
- [x] 5. 手动候选 GitHub URL 分析
- [x] 6. 项目文档解析和本地项目库落库
- [x] 7. 项目评分与推荐
- [x] 8. 两个月学习计划生成
- [x] 9. 项目级问答能力
- [x] 10. SSE 流式过程展示
- [x] 11. Redis 热点缓存和三层召回优化

## 12. 暂不进入 MVP 的能力

- 完整自动 GitHub 大规模搜索
- 复杂动态 Agent 编排
- 专用 rerank 模型接入
- 多租户商业化计费页面
- Kubernetes 部署
- 完整可视化大屏
