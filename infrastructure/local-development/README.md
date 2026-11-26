# 本地中间件

此目录维护 `euframe_next` 的 PostgreSQL、Redis、RabbitMQ/STOMP 编排、镜像基线及 Redis ACL 初始化脚本。真实凭据和数据不纳入版本管理。工作区根目录的 Compose 入口通过 `include` 引用本目录，避免维护两套服务配置。

## 版本基线

`middleware-images.properties` 是开发和集成测试的共同版本来源：PostgreSQL 19.0、Redis 8.12.0、RabbitMQ 4.4.1。镜像同时固定完整版本和清单摘要，升级时更新此文件并执行迁移及回归验证，不通过 `latest` 或主版本标签隐式升级。

版本依据为 [PostgreSQL 支持列表](https://www.postgresql.org/support/versioning/)、[Redis 稳定发布](https://github.com/redis/redis/releases)、[RabbitMQ 稳定发布](https://github.com/rabbitmq/rabbitmq-server/releases) 和 [Docker 官方镜像清单](https://github.com/docker-library/official-images/tree/master/library)，核对日期为 2026-11-26。仅用于 S3 测试的 MinIO 源码版本和 Go 构建镜像也在此文件维护。

PostgreSQL 19 是此次选择的最新稳定版本。当前 Spring Boot 管理的 Flyway 11.7.2 会提示该数据库版本超出其已声明测试范围；核对 Flyway 13.13.0 源码，其声明上限仍为 PostgreSQL 18，因此未为消除提示而引入一次无效的大版本依赖升级。兼容性以本项目的空库迁移、历史升级、全量集成测试及浏览器验收为依据，不能将本项目验证等同于 Flyway 官方支持声明。

## 启动

已有工作区从根目录执行 `docker compose up -d --wait`。根目录 `.env` 的 `EUFRAME_SERVICE_DATA_DIR` 指定现有 `docker-data` 的绝对路径。不要另起一个占用相同端口的 stack。

独立克隆后端时，将 `env.example` 复制为 `.env` 并填写独立开发密码。RabbitMQ 与 STOMP 使用同一用户时，用户名和密码分别保持一致。从后端根目录执行：

```powershell
node --env-file=infrastructure/local-development/.env infrastructure/local-development/prepare-redis.mjs
docker compose --env-file infrastructure/local-development/middleware-images.properties --env-file infrastructure/local-development/.env -f infrastructure/local-development/compose.yml up -d --wait
```

独立克隆默认在本目录 `.local-services/` 保存数据。PostgreSQL 使用 `postgres/19/docker/`，Redis 使用 `redis/`，RabbitMQ 使用 `rabbitmq/data/`。端口仅绑定 `127.0.0.1`。容器使用 Compose 自动命名，日志采用 `local` 驱动并限制每个服务最多 3 个 10 MB 日志文件。

RabbitMQ 保留 Management、Prometheus 和 STOMP 插件；启用列表统一由 `rabbitmq-enabled-plugins` 管理。RabbitMQ 的持久化节点名继续使用 `rabbit@euframe-rabbitmq`；它与 Compose 项目名独立，修改项目名时不能随意改变已有节点标识。PostgreSQL 启用项目已有的 `pg_stat_statements` 扩展所需预加载库。

Redis 初始化脚本使用密码哈希，并读取业务模块维护的 ACL 增量，不覆盖已有 ACL。已有环境应增量补齐业务所需权限，不能重新初始化数据目录。`redis.conf` 保留 AOF 每秒落盘，并将自动重写最小体积设为 16 MB，避免少量存量键长期保留大量过期命令。使用 `docker compose ... config --quiet` 验证配置，避免把展开后的真实凭据写入日志。

## 升级与空间管理

PostgreSQL 大版本升级须先备份所有数据库和角色，再向新版本的独立目录恢复，并核对各表内容、行数和序列；不能直接用新镜像打开旧版本数据目录。RabbitMQ 升级须遵循官方升级路径、确认稳定 feature flags 已启用，并保留停机备份。Redis 升级须保留 ACL、RDB/AOF，并验证实际应用账户的命令与键权限。

集成测试创建独立临时容器，但使用与开发相同的镜像摘要，因此共用下载缓存。保留当前三个服务镜像、Ryuk 和当前 MinIO 测试镜像即可。MinIO 镜像按源码、工具链和 Dockerfile 内容生成标识，存在时不再次构建；最终镜像不包含 Go 工具链或 Debian 基础系统。

升级验收后只清理已确认无容器引用的旧版本、过期测试镜像和构建缓存。不要使用带 `--volumes` 的全局清理，也不要把当前测试镜像当作无用镜像删除，否则下一次测试会重新下载或编译。删除旧数据库目录前须有已验证的备份，并确认新目录已被运行中的服务挂载。
