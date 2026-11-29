# EUFrame 后端文档

| 需要完成的工作 | 入口 |
| --- | --- |
| 首次启动后端、准备 PostgreSQL、Redis、RabbitMQ，核对三个环境的镜像 | [开发环境与中间件版本](operations/middleware.md) |
| 确定业务归属、跨模块依赖、权限和事务边界 | [架构与业务规则](architecture.md) |
| 设计表和索引、升级 Flyway、维护快照和历史数据 | [数据库与迁移](database.md) |
| 实现改动、运行测试、维护接口台账、检查依赖 | [开发与验证](development.md) |
| 对接网页、官方 App、开发者应用、收款或文件存储 | [API 接入](api/README.md) |
| 发布、健康检查、备份恢复、轮换凭据、排查消息积压 | [运行与恢复](operations/runbook.md) |
| 配置私有 R2 桶、Worker、缓存及下载核销 | [媒体网关运维](operations/media-gateway.md) |

接口变更从 [操作台账](api/operations.tsv) 核对，外部目录客户端从 [OpenAPI 3.1 规范](api/public-v1.openapi.json) 生成请求。运行中的开发、预览实例还可提供按使用方分组的 Springdoc 规范。
