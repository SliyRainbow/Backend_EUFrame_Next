# 宝塔生产中间件

RabbitMQ 的插件清单从宿主机 `/www/dk_project/eypa_rabbitmq/config/enabled_plugins` 只读挂载。部署或迁移前，在本目录执行以下命令安装清单，再用宝塔原项目重建 RabbitMQ 容器。插件名可以公开读取，账号和密码继续由原项目环境提供。数据卷与节点名须沿用原配置。

```sh
install -d -m 0755 /www/dk_project/eypa_rabbitmq/config
install -m 0644 rabbitmq/enabled_plugins /www/dk_project/eypa_rabbitmq/config/enabled_plugins
```

容器启动后用 `docker exec eypa_rabbitmq rabbitmq-diagnostics -q listeners` 确认 61613 上的 STOMP 监听。宝塔编排目录权限收紧曾使容器无法读取该目录中属主为 root 的插件清单。

三个编排项目及容器分别使用 `eypa_postgresql`、`eypa_redis`、`eypa_rabbitmq`，加入现有外部网络 `baota_net`。项目文件存放于 `/www/server/panel/data/compose/<项目名>/docker-compose.yaml`，可通过宝塔 Docker「容器编排」页查看、启动、停止及读取日志。

镜像版本从 `../../local-development/middleware-images.properties` 读取，发布时将相应的完整镜像引用写入各项目同目录的私有 `.env`。凭据也放在 `.env`，文件权限为 `0600`；Redis ACL 只保存密码哈希。不要维护另一套浮动版本标签。`createdBy: bt_apps`、明确的容器名称、标准 Compose 资源限制及有界 `json-file` 日志与现有宝塔环境保持一致。

数据保存于 `/www/dk_project/eypa_postgresql/data`、`/www/dk_project/eypa_redis/data`、`/www/dk_project/eypa_rabbitmq/data`，与编排文件分离，不占用用户资料盘 `/data`。PostgreSQL 19 数据目录是挂载根目录下的 `19/docker`。RabbitMQ 保留节点标识 `rabbit@bt-rabbitmq`，变更容器名称时不改变节点标识。端口沿用现有部署；Redis 只向本机发布 6379，PostgreSQL 保留本机与既有局域网地址，RabbitMQ 保留既有 AMQP、管理台及本机 STOMP 端口。

升级前备份所有数据库、角色、编排、环境文件和中间件持久化数据，并验证恢复。PostgreSQL 大版本通过独立目录恢复迁移；RabbitMQ 3.13 先升级到 4.2、启用相应稳定功能，再升级到 4.4，不能直接把 3.13 数据目录交给 4.4。第三方插件须核对使用情况及兼容性，本项目通过数据库 outbox 实现事件派发，不依赖延迟消息插件。

Redis 从宝塔插件迁移时先检查卸载保留目录及 RDB/AOF，恢复后验证原账号、登录会话及键空间。应用使用受限账户，权限来源是业务模块维护的 `redis/*-permissions.txt`；保留其他已使用账户的兼容性，不能因迁移而无依据地撤销其权限。

PostgreSQL 19 已通过本项目完整回归；当前 Flyway 仍会提示超出其官方已测试范围，详见开发中间件文档。生产发布记录应保存构建哈希、源码清单、迁移版本、验证结果与回滚位置。清理只针对本项目已确认不用的镜像、旧插件文件和临时验证数据，不对服务器执行全局 prune。

RabbitMQ 健康检查同时执行 `check_running` 和 `check_port_connectivity`。仅检查 Erlang 节点 `ping` 会在应用尚未加载完持久化元数据时提前成功，不能据此启用 feature flags 或启动业务应用。

前端继续使用宝塔 Node 项目 `Frontend_euframe_community` 的启动脚本和 PID 文件。由短生命周期发布任务启动前端时，应创建独立的进程管理单元，避免发布任务退出后其整个进程组被回收；不能只依赖 `nohup` 或 `setsid` 脱离 systemd cgroup。宝塔 PID 状态与开机启动配置应在发布后核对。

2026-11-26 生产发布记录位于 `/www/backup/euframe-next/deployments/20261126-middleware-apps/`，应用迁移版本为 V134。升级前四个数据库的 296 张表及序列已在新实例逐项比较。旧 PostgreSQL 数据目录已经迁出并从主机 `/data` 清理；回滚须从该记录下的 `rollback/final-dumps` 恢复到独立目录，不能再引用已清理的旧数据路径。Redis 卸载备份中未过期的键已恢复，过期键按原 TTL 自然失效。
