# GitHub 上传前清理记录

本文件记录本次为了上传个人 GitHub 仓库而做的脱敏和项目定位清理。

## 已清理的敏感信息

- 已将 `.env.local` 中的真实模型 API Key 替换为占位值。
- 已在 `.gitignore` 中明确忽略本地密钥、证书、日志和运行产物：
  - `.env`
  - `.env.*`
  - `*.pem`
  - `*.key`
  - `*.p12`
  - `*.jks`
  - `*.keystore`
  - `logs/`
  - `reports/`
  - `.runtime/`
- 已将脚本和 Docker Compose 中容易触发 GitHub secret scanning 的 `sk-*` 风格占位符改为普通占位值。

注意：如果真实 API Key 曾经在本地文件中出现过，建议到模型服务商控制台轮换该 Key。

## 已清理的旧业务入口

原项目中存在课程咨询、校区查询、试听预约相关 demo 业务。当前项目定位调整为“项目规划与问答助手”，因此已做以下处理：

- 默认系统提示词已从课程客服改为项目规划与知识库问答助手。
- `serviceChatClient` 不再默认挂载课程工具。
- `BuiltinToolRuntime` 当前只支持 `rag_search`。
- `ActionSchemaRegistry` 不再注册以下旧动作：
  - `query_school`
  - `query_course`
  - `add_course_reservation`
- ReAct 规划器允许的默认动作已收敛为：
  - `rag_search`
  - `finish`
- 已删除旧课程工具文件：
  - `src/main/java/com/enterprise/iqk/tools/CourseTools.java`
- 前端首页标识、示例问题和本地存储 key 已改为项目规划与问答助手相关表达。
- `README.md` 已重写为当前项目自己的说明，不再指向原作者仓库。

## 保留的历史底层代码

以下内容暂未批量删除：

- `Course`
- `School`
- `CourseReservation`
- 对应 Mapper / Service / 数据库迁移表
- 部分旧 demo/evaluation 文档

保留原因：

1. 这些文件与历史 Flyway 迁移、MyBatis 扫描和测试资产有关。
2. 批量删除需要同步迁移脚本、测试数据、服务实现和文档，风险较高。
3. 当前它们已经不再作为默认 Agent 工具暴露，不会影响“项目规划与问答助手”的主流程。

后续如需进一步瘦身，可以单独做一次“legacy course domain removal”，逐步删除实体、Mapper、Service、迁移种子数据和评测样例。

## 已验证

- 后端编译：`mvn -q -DskipTests compile`
- 后端测试：`mvn -q test`
- 前端类型检查：`npm.cmd run typecheck`

验证时使用 JDK 17。
