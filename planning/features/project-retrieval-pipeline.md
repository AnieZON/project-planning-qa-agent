# 三层项目召回

## 功能目标

构建 `Redis -> MySQL -> GitHub` 的项目召回流程，在高并发和重复请求场景下降低数据库、GitHub API 和模型调用压力。

## 召回顺序

```text
Redis 热点项目缓存
-> MySQL 本地项目库
-> GitHub 外部检索
```

## Redis 召回

适合召回近期高频项目。

使用数据：

- hot_project:zset
- hot_project:data:{projectId}

命中后直接返回项目摘要、技术栈、链接和历史评分。

## MySQL 召回

适合召回历史分析过的项目。

查询条件包括：

- 技术栈
- 目标岗位
- 编程语言
- 项目质量分
- 最近分析时间

## GitHub 召回

当 Redis 和 MySQL 候选不足时，调用 GitHub Search API。

搜索关键词来自：

- JD 技术栈
- 用户偏好技术栈
- 目标岗位
- 缺失能力

## 跳过外部检索条件

如果 Redis + MySQL 已经满足：

- 候选项目数量足够
- 覆盖 Java/Spring AI 和 Python/LangChain 两类生态
- 最高匹配分达到阈值

可以跳过 GitHub 检索。

## MVP 验收标准

- 支持优先查 Redis。
- Redis 不足时查 MySQL。
- MySQL 不足时支持手动候选 URL 或 GitHub 搜索。
- 召回结果统一转换为候选项目结构。

