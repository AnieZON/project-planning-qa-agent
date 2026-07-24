# 项目文档 RAG

## 功能目标

将项目 README/docs 作为知识文档进入 VectorStore，在生成学习计划或回答项目细节时，优先基于项目文档检索结果生成答案。

## 入库流程

```text
README/docs
-> 文本清洗
-> 文档切块
-> embedding 向量化
-> 写入 VectorStore
```

## Metadata

每个 chunk 需要带：

- projectId
- repo
- sourceFile
- chunkIndex
- language
- techStack
- tenantId

## 检索流程

```text
用户目标 + JD 技术栈 + 项目名
-> 构造 query
-> VectorStore similaritySearch
-> 按 projectId 过滤
-> 取 topK chunk
-> 拼接上下文
-> 交给 LearningPlannerAgent
```

## 作用场景

- 生成项目学习计划
- 回答项目如何部署
- 解释项目核心模块
- 生成源码阅读顺序
- 生成简历项目描述

## MVP 验收标准

- 支持将 README 文本切块。
- 支持写入当前项目已有 VectorStore。
- 支持按 projectId 检索相关 chunk。
- 学习计划生成时能引用项目文档内容。

