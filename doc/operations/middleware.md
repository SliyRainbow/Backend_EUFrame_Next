# 开发环境与中间件版本

[共享镜像清单](../../euframe-testkit/src/main/resources/META-INF/euframe/middleware-images.properties) 是集成测试与推荐部署环境的版本基线。PostgreSQL、Redis、RabbitMQ 与 Meilisearch 同时固定发行标签和仓库清单摘要。核对日期为 **2026-12-14**。

| 服务 | 当前稳定版本与项目变体 | 使用方 |
| --- | --- | --- |
| PostgreSQL | 19.0，`19.0-trixie` | 开发、Testcontainers、生产 |
| Redis | 8.12.0，`8.12.0-alpine` | 开发、Testcontainers、生产 |
| RabbitMQ | 4.4.1，`4.4.1-management-alpine` | 开发、Testcontainers、生产 |
| Meilisearch | 1.60.1，`v1.60.1` | 开发、Testcontainers、生产（可选启用，未启用或维护时自动降级 PostgreSQL） |

核对稳定发行版及所选镜像变体，并按部署平台核对清单。本次沿用站点验证通过的索引摘要。[PostgreSQL 发行资料](https://www.postgresql.org/versions.json) · [Redis 稳定版](https://github.com/redis/redis/releases/latest) · [RabbitMQ 稳定版](https://github.com/rabbitmq/rabbitmq-server/releases/latest) · [Meilisearch 稳定版](https://github.com/meilisearch/meilisearch/releases/latest) · [Docker 官方镜像清单](https://github.com/docker-library/official-images/tree/master/library)

## 测试如何复用镜像

Compose 服务显式使用 `pull_policy: missing`。testkit 在构建时将同一份清单放入 classpath，向 Testcontainers 传递库名和固定摘要。Testcontainers 默认先查本机 Docker daemon 的镜像缓存，精确摘要缺失时才拉取。每套测试创建独立容器、随机宿主端口及一次性数据。日志里的 `Creating container for image` 表示从镜像创建实例。Docker 事件中的 `image pull` 则表示发生了拉取操作。

复用需要使用同一个 Docker context、本机平台和匹配的摘要。开发进程及其持久卷可以在测试期间继续服务。Ryuk 管理测试资源回收，由 Testcontainers 确定版本。S3 集成测试额外使用 MinIO，首次按固定源码发行、提交与 Go 构建镜像生成本地镜像。Dockerfile、源码和工具链的指纹相同时复用该镜像。本地清理代码产物无需移除这些可复用的镜像。[MinIO 构建输入](../../euframe-storage-adapter/src/test/resources/minio/Dockerfile) · [MinIO 稳定版](https://github.com/minio/minio/releases/latest)

可在测试前另开终端运行 `docker events --filter type=image --filter event=pull`，按镜像名核对实际拉取事件。本机同时保留开发容器时，可用 `docker compose config --images` 查看配置引用，用 `docker image inspect` 核对本地 RepoDigests。

## 启动开发栈

PostgreSQL 启用 `pg_stat_statements`，19 版数据挂载在 `/var/lib/postgresql`。Redis ACL 来自各业务模块的权限片段（`src/main/resources/redis/*-permissions.txt`），已有账户的变更按最小增量协调。RabbitMQ 启用 `rabbitmq_management`、`rabbitmq_prometheus` 和 `rabbitmq_stomp` 插件；应用的 STOMP 宿主端口读取 `EUFRAME_STOMP_PORT`，容器内为 61613。Meilisearch 默认监听 `127.0.0.1:7700`，启用 `MEILI_NO_ANALYTICS=true` 并通过 `MEILI_MAX_INDEXING_MEMORY=512Mb` 约束索引峰值内存。

若在完整本地工作区中开发，可在工作区根目录直接通过编排入口启动：

```sh
docker compose config --images
docker compose up -d --wait
```

## 启动应用

为 Spring 应用提供 `EUFRAME_DB_URL`、数据库与 Redis 凭据、RabbitMQ 与 STOMP 的地址及凭据、`EUFRAME_JWT_SECRET`；启用外部分词检索时一并提供 `EUFRAME_MEILISEARCH_ENABLED=true`、`EUFRAME_MEILISEARCH_URL` 与 `EUFRAME_MEILISEARCH_API_KEY`。工作区启动可读取上层 `.env` 作为默认配置，操作系统环境与 Spring 命令行配置优先。独立检出使用其他文件时，显式传入 `-Deuframe.env-file=/absolute/path/to/.env` 或 `EUFRAME_ENV_FILE`。[应用配置](../../euframe-server/src/main/resources/application.yml)

```sh
mvn -B package -DskipTests
java "-Dspring.profiles.active=dev" -jar euframe-server/target/euframe-server-1.1.0.jar
```

## 发布与升级

1. 确认上游正式发行、项目变体及目标平台清单，更新共享镜像清单中的标签和摘要。仅标签重新发布时，先比较目标架构的清单和镜像配置。
2. 运行迁移、消息、缓存与全文检索集成回归，按风险在独立副本演练旧数据升级与恢复。
3. 开发与 1Panel 生产发布使用该次验证的同一份镜像摘要，发布前核验目标主机容器的 `Config.Image` 和本地 RepoDigests。
