# EUFrame NEXT 后端

EUFrame NEXT 收录视频、音乐、图集、文学和游戏，并提供论坛、创作审核与实物商城。后端使用 Java 21、Spring Boot、PostgreSQL、Redis、RabbitMQ 和对象存储，通过 REST 和 STOMP 为 Nuxt 与官方客户端服务。[配套前端](https://github.com/SliyRainbow/Frontend_EUFrame_Next)

## 开始使用

1. 按[开发环境与中间件版本](doc/operations/middleware.md)准备凭据、Redis ACL 和 Docker 服务。
2. 在后端根目录编译并以开发配置启动。单独检出时可用 `EUFRAME_ENV_FILE` 指定应用配置文件。

```sh
mvn -B package -DskipTests
java "-Dspring.profiles.active=dev" -jar euframe-server/target/euframe-server-1.1.0.jar
```

## 文档

- 接入方可从 [API 接入](doc/api/README.md)、[HTTP 操作台账](doc/api/operations.tsv) 或 [公开 OpenAPI 规范](doc/api/public-v1.openapi.json) 开始。
- 开发人员可查阅[架构与业务规则](doc/architecture.md)、[数据库与迁移](doc/database.md)和[开发与验证](doc/development.md)。
- 部署人员可查阅[运行与恢复](doc/operations/runbook.md)及[媒体网关运维](doc/operations/media-gateway.md)。

[完整文档目录](doc/README.md)
