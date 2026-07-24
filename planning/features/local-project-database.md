# 本地项目库与结果持久化

## 功能目标

将检索、阅读和推荐过的项目沉淀为本地项目知识库，避免重复分析，提高后续推荐效率。

## 建议数据表

### job_agent_project

保存项目基础信息：

- id
- projectName
- projectUrl
- githubOwner
- githubRepo
- language
- stars
- techStackJson
- projectSummary
- readmeSummary
- suitableRolesJson
- lastAnalyzedAt
- createdAt
- updatedAt

### job_agent_request

保存用户请求：

- id
- tenantId
- targetRolesJson
- learningWeeks
- preferredTechStackJson
- rawPayloadJson
- createdAt

### job_agent_recommendation

保存推荐结果：

- id
- requestId
- projectId
- matchScore
- matchedTechStackJson
- missingTechStackJson
- reason
- risk
- learningPlanJson
- createdAt

## 数据流

```text
GitHub 检索或手动 URL
-> 文档解析
-> 技术栈识别
-> 摘要生成
-> 写入 job_agent_project
-> 推荐结果写入 job_agent_recommendation
```

## MVP 验收标准

- 项目分析结果能落库。
- 同一 GitHub URL 再次分析时可以复用历史记录。
- 推荐结果能与请求关联。
- 后续可以作为 MySQL 召回来源。

