# Redis 热点项目缓存

## 功能目标

针对高频访问和高频推荐项目构建热点缓存，降低高并发场景下 MySQL 查询、GitHub API 调用和模型重复分析成本。

## 热度分行为

建议加分规则：

- 搜索命中：+1
- 详情查看：+2
- 被推荐：+5
- 加入学习计划：+8
- 收藏或标记学习：+10

## Redis Key

建议使用：

- hot_project:zset
- hot_project:data:{projectId}
- hot_project:cleanup

## 阈值

建议：

- HOT_THRESHOLD = 50
- COLD_THRESHOLD = 30

热度高于 HOT_THRESHOLD 时写入 Redis。

热度低于 COLD_THRESHOLD 时标记为待清理。

## 时间衰减

定时任务每隔一段时间执行：

```text
score = score * 0.85
```

这样没人访问的项目会自然降温，持续被访问的项目会保持热点。

## 清理流程

```text
低于 COLD_THRESHOLD
-> 标记 cleanup
-> 延迟一段时间后再次检查
-> 仍然低于阈值则删除 Redis 数据
```

## MVP 验收标准

- 项目被推荐后能增加热度分。
- 超过阈值能写入 Redis。
- 定时任务能衰减热度。
- 低于阈值能标记待清理。

