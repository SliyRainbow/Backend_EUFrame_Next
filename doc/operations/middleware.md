# 开发环境与中间件版本

[共享镜像清单](../../infrastructure/middleware-images.properties) 是开发 Compose、集成测试和生产部署的版本来源。PostgreSQL、Redis、RabbitMQ 同时固定发行标签和仓库清单摘要。核对日期为 **2026-11-30**。

| 服务 | 当前稳定版本与项目变体 | 使用方 |
| --- | --- | --- |
| PostgreSQL | 19.0，`19.0-trixie` | 开发、Testcontainers、宝塔 |
| Redis | 8.12.0，`8.12.0-alpine` | 开发、Testcontainers、宝塔 |
| RabbitMQ | 4.4.1，`4.4.1-management-alpine` | 开发、Testcontainers、宝塔 |

核对稳定发行版及所选镜像变体，并按部署平台核对清单。11 月 30 日 PostgreSQL 的 19.0 多架构索引已有重发，既有基线与当日标签指向同一份 `linux/amd64` 子清单及镜像配置。本次沿用站点使用的索引摘要。[PostgreSQL 发行资料](https://www.postgresql.org/versions.json) · [Redis 稳定版](https://github.com/redis/redis/releases/latest) · [RabbitMQ 稳定版](https://github.com/rabbitmq/rabbitmq-server/releases/latest) · [Docker 官方镜像清单](https://github.com/docker-library/official-images/tree/master/library)

## 测试如何复用镜像

Compose 服务显式使用 `pull_policy: missing`。testkit 在构建时将同一份清单放入 classpath，向 Testcontainers 传递库名和固定摘要。Testcontainers 默认先查本机 Docker daemon 的镜像缓存，精确摘要缺失时才拉取。每套测试创建独立容器、随机宿主端口及一次性数据。日志里的 `Creating container for image` 表示从镜像创建实例。Docker 事件中的 `image pull` 则表示发生了拉取操作。

复用需要使用同一个 Docker context、本机平台和匹配的摘要。开发进程及其持久卷可以在测试期间继续服务。Ryuk 管理测试资源回收，由 Testcontainers 确定版本。S3 集成测试额外使用 MinIO，首次按固定源码发行、提交与 Go 构建镜像生成本地镜像。Dockerfile、源码和工具链的指纹相同时复用该镜像。本地清理代码产物无需移除这些可复用的镜像。[MinIO 构建输入](../../euframe-storage-adapter/src/test/resources/minio/Dockerfile) · [MinIO 稳定版](https://github.com/minio/minio/releases/latest)

可在测试前另开终端运行 `docker events --filter type=image --filter event=pull`，按镜像名核对实际拉取事件。本机同时保留开发容器时，可用 `docker compose config --images` 查看配置引用，用 `docker image inspect` 核对本地 RepoDigests。

## 启动开发栈

**已有完整工作区。** 现有 `.env` 中的 `EUFRAME_SERVICE_DATA_DIR` 指向原数据目录。在工作区根目录执行以下命令。第一条只显示解析后的镜像引用。

```sh
docker compose config --images
docker compose up -d --wait
```

**单独检出后端。** 在后端根目录，将 [env.example](../../infrastructure/local-development/env.example) 复制为同目录的 `.env`，填写开发凭据。首次准备 Redis ACL 后再启动。已有数据环境沿用原数据目录与 ACL。独立克隆默认数据目录为 `infrastructure/local-development/.local-services/`。

```sh
node --env-file=infrastructure/local-development/.env infrastructure/local-development/prepare-redis.mjs
docker compose --env-file infrastructure/local-development/.env --env-file infrastructure/middleware-images.properties -f infrastructure/local-development/compose.yml up -d --wait
```

PostgreSQL 启用 `pg_stat_statements`，19 版数据挂载在 `/var/lib/postgresql`。Redis ACL 来自当前业务模块的权限片段，已有账户的变更按最小增量协调。RabbitMQ 启用项目插件清单中的管理、监控和 STOMP 插件，已有数据沿用节点名 `rabbit@euframe-rabbitmq`。应用的 STOMP 宿主端口读取 `EUFRAME_STOMP_PORT`，容器内为 61613。[开发 Compose](../../infrastructure/local-development/compose.yml) · [Redis ACL 初始化](../../infrastructure/local-development/prepare-redis.mjs)

## 启动应用

为 Spring 应用提供 `EUFRAME_DB_URL`、数据库与 Redis 凭据、RabbitMQ 与 STOMP 的地址及凭据、`EUFRAME_JWT_SECRET`。工作区启动可读取上层 `.env` 作为默认配置，操作系统环境与 Spring 命令行配置优先。独立检出使用其他文件时，显式传入 `-Deuframe.env-file=/absolute/path/to/.env` 或 `EUFRAME_ENV_FILE`。Compose 示例仅包含启动中间件需要的变量。[应用配置](../../euframe-server/src/main/resources/application.yml)

```sh
mvn -B package -DskipTests
java "-Dspring.profiles.active=dev" -jar euframe-server/target/euframe-server-1.1.0.jar
```

## 发布与升级

1. 确认上游正式发行、项目变体及目标平台清单，更新共享文件中的标签和摘要。仅标签重新发布时，先比较目标架构的清单和镜像配置。
2. 运行 `node --test tools/middleware-images.test.mjs` 和迁移、消息、缓存回归。按风险在独立副本演练旧数据升级与恢复。
3. 开发与发布使用该次验证的同一份清单。纯 Compose 部署将私有凭据文件放在前、共享版本文件放在后传入 `--env-file`。保持宿主环境中独立的 `EUFRAME_*_IMAGE` 覆盖为空，发布前看 `config --images`。
4. 宝塔面板用渲染后的编排文件，生成方式见[生产运行手册](runbook.md)。核验目标主机容器的 `Config.Image` 和本地 RepoDigests，记录部署的摘要。应用环境文件仍由目标环境保存。
