# GitHub 项目文档解析

## 功能目标

读取候选 GitHub 项目的说明文档和关键配置文件，提取项目摘要、技术栈、部署方式、模块结构和学习价值。

## 读取文件

优先读取：

- README.md
- docs/
- pom.xml
- build.gradle
- requirements.txt
- pyproject.toml
- package.json
- docker-compose.yml
- Dockerfile

## 提取内容

- 项目名称
- 项目摘要
- 主要技术栈
- 后端技术
- 前端技术
- 数据库
- 中间件
- AI 相关能力
- 部署方式
- 项目模块
- 学习价值
- 二开空间

## 实现建议

- GitHub Contents API 读取文件。
- Markdown 用文本解析即可，第一版不需要复杂 AST。
- pom.xml 使用 XML 解析。
- package.json 使用 JSON 解析。
- docker-compose.yml 使用 YAML 解析。
- 模型负责生成项目摘要和学习价值总结。

## MVP 验收标准

- 输入 GitHub URL 能解析 owner/repo。
- 能读取 README。
- 能识别至少 Java/Python/Node/Docker 相关技术栈。
- 能生成项目摘要。
- 分析结果能写入 MySQL。

