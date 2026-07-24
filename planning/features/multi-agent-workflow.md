# 多 Agent 工作流

## 功能目标

将“岗位项目学习规划”拆成多个专业 Agent，由主控 Orchestrator 按固定顺序调用，保证流程稳定、输出可追踪。

## Agent 列表

1. `JobProjectOrchestratorAgent`
2. `JDAnalyzerAgent`
3. `SkillGapAgent`
4. `ProjectSearchAgent`
5. `ProjectReaderAgent`
6. `ProjectEvaluatorAgent`
7. `LearningPlannerAgent`
8. `ResumeWriterAgent`

## 执行顺序

```text
Orchestrator
-> JDAnalyzer
-> SkillGap
-> ProjectSearch
-> ProjectReader
-> ProjectEvaluator
-> LearningPlanner
-> ResumeWriter
```

## Agent 通信方式

第一版不做多个模型之间的自由对话，而是使用：

- 共享任务上下文
- 结构化 JSON 输出
- Orchestrator 显式传递上一步结果

## 上下文对象

上下文建议包含：

- taskId
- tenantId
- 原始请求
- JD 分析结果
- 用户能力差距
- 候选项目
- 项目文档分析结果
- 项目评分结果
- 学习计划
- 简历表达

## 记录要求

每个 Agent step 需要记录：

- agentName
- inputJson
- outputJson
- status
- latencyMs
- inputTokens
- outputTokens
- errorMessage

## MVP 验收标准

- 能按固定顺序执行完整流程。
- 每个 step 都能通过 SSE 输出状态。
- 任一 step 失败时能返回明确错误。
- 最终能汇总为完整推荐报告。

