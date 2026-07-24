# 项目级问答能力

## 功能目标

在用户给出 GitHub 项目或系统推荐出项目后，支持围绕指定项目进行持续问答。系统回答时必须优先基于该项目的 README、docs、配置文件和已生成的项目摘要，不应把其他项目的内容混入当前项目回答。

## 现有能力与差距

当前 Project Planning QA Agent 已具备文档级 RAG 能力：

```text
文档上传
-> 切块
-> 向量化
-> 检索
-> 生成回答
```

二开需要补齐项目级能力：

```text
GitHub 项目 URL
-> 自动读取项目文档
-> 绑定 projectId
-> 项目文档入库
-> 针对 projectId 检索
-> 围绕该项目持续问答
```

## 触发场景

项目级问答有两种入口：

1. 用户点击推荐结果中的某个项目，进入该项目问答。
2. 用户手动输入 GitHub URL，系统分析并建立项目知识库后进入问答。

## 输入结构

建议请求包含：

```json
{
  "projectId": "project-planning-qa-agent",
  "projectUrl": "https://github.com/your-github-username/project-planning-qa-agent",
  "question": "这个项目的核心链路是什么？",
  "chatId": "project-qa-xxx",
  "modelProfile": "balanced"
}
```

## 文档入库要求

项目文档进入 VectorStore 时，chunk metadata 必须包含：

- projectId
- projectUrl
- githubOwner
- githubRepo
- sourceFile
- chunkIndex
- tenantId
- techStack

其中 `projectId` 是项目级问答隔离的关键字段。

## 检索流程

```text
用户选择项目并提问
-> 根据 projectId 构造过滤条件
-> VectorStore similaritySearch
-> 只召回该项目相关 chunk
-> 结合项目摘要和 README 摘要
-> 生成回答
```

检索时必须带 projectId 过滤：

```text
project_id == 当前项目
```

如果还需要租户隔离，则叠加：

```text
tenant_id == 当前租户 && project_id == 当前项目
```

## 回答要求

回答应包含：

- 直接答案
- 依据来源
- 相关文件
- 如果资料不足，应明确说明“不足以从当前项目文档判断”

不要在证据不足时强行编造。

## 支持的问题类型

第一版重点支持：

- 项目做什么
- 项目用了哪些技术栈
- 项目如何启动
- 项目核心模块有哪些
- 源码应该按什么顺序读
- 哪些功能适合二开
- 如何把项目写进简历
- 面试时如何讲这个项目

## 与学习计划的关系

项目级问答应该复用推荐阶段已经生成的项目分析结果。

例如：

- 项目摘要来自本地项目库。
- 技术栈来自 ProjectReaderAgent。
- 文档上下文来自 ProjectRagService。
- 简历表达可复用 ResumeWriterAgent。

## 数据持久化

建议保存：

- 项目问答会话
- 用户问题
- 回答内容
- 引用 chunk
- projectId
- tenantId
- createdAt

可以复用现有 conversation 表，也可以后续新增项目问答表。

## SSE 输出

项目级问答可以继续使用 SSE：

```text
event: trace
event: token
event: done
event: error
```

trace 中建议展示：

- 检索项目
- 召回文档数
- 使用的 sourceFile
- 是否命中项目知识库

## MVP 验收标准

- 用户能选择某个推荐项目并提问。
- 问答时只检索该项目文档。
- 回答能返回引用来源。
- 项目文档不足时能明确说明。
- 问答记录能按 projectId 追踪。

