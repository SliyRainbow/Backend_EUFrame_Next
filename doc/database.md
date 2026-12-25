# 数据库与迁移

PostgreSQL 是业务事实来源，Hibernate 以 `ddl-auto: validate` 启动。源码的当前最高迁移为 V168，部署环境的已执行版本以自身的 `flyway_schema_history` 为准。SQL 和 Java 两类迁移共用版本序列。[SQL 迁移](../euframe-server/src/main/resources/db/migration) · [Java 迁移](../euframe-server/src/main/java/db/migration)

## 数据归属与查询

应用按职责使用 14 个 schema。identity、growth、ledger、decoration、theme 管理账号及权益，content、forum、interaction、collection、moderation、recommendation、message 管理内容、社区和通信，commerce 和 system 管理交易与配置。跨模块读写通过契约或明确的只读投影，迁移脚本和专门的约束测试维护数据库层关系。

- 主表记录实体生命周期，扩展表保存品类特有字段，多值关系保存为带外键、位置或业务唯一约束的子表。价格、商品名、收货信息等成交事实按订单快照保留。引用同一媒体的多篇作品共用资产身份。
- 为状态转换、数量、金额、幂等键和所有权选择合适的外键、唯一键、检查约束或版本条件。金额按定点数处理。入库前校验用于给出业务反馈，数据库约束负责并发时的不变量。
- SQL 使用绑定参数。排序字段来自固定枚举，列表在过滤后分页，再批量加载本页的作者、标签与预览。按实际谓词和排序设计复合、部分或文本索引。持续增长的历史、消息和动态使用稳定游标，后台及显式页码查询使用有界 offset。
- 写用例拥有事务。库存、购物车、支付回执、评论线程、版务等路径有各自的加锁顺序和重试语义。数据库读取默认 `READ COMMITTED`，需要多次读取同一快照的资料聚合显式选择隔离级别。外部存储调用、支付网关及 RabbitMQ 确认放在短数据库事务之外。
- 数据库版本号参与缓存失效，详情读取单独判断当前账号权限。引用投影、媒体删除任务和异步回执属于持久业务数据。迁移、备份和恢复时一并处理。

## 修改结构

## 已部署迁移脚本的安全修订

V157 与 V165 的开发版脚本已收紧为保留已编辑文档，并仅处理 V164 映射出的单章遗留作品。它们可能已在开发或预发布环境执行。上线前先备份并核对 `flyway_schema_history`，在确认变更只收紧未来写入后使用 Flyway `repair` 更新这两个脚本的校验值，再执行一次空库和代表性旧数据演练。禁止直接删除历史记录或跳过 Flyway 校验。

1. 检查两个迁移目录，取下一未使用版本。已经部署的脚本及 Java 迁移校验值保持可复验，后续修正追加迁移。
2. 记录回填来源、可能占用的锁、上线顺序和恢复方式。在隔离库用空库及代表性旧数据演练。查询路径变更用真实 PostgreSQL 检查结果、稳定顺序、约束及 `EXPLAIN (ANALYZE, BUFFERS)`。
3. 从正式 Flyway 迁移重新生成 testkit 的建库快照，包含结构和种子数据，检查差异后运行迁移一致性与受影响模块的集成测试。以下命令在后端根目录执行。

```sh
mvn -B -pl euframe-server -am test "-Dtest=IntegrationSchemaSnapshotTest" "-Deuframe.regen.snapshot=true" "-Dsurefire.failIfNoSpecifiedTests=false"
mvn -B -pl euframe-server -am test "-Dtest=DatabaseMigrationTest,IntegrationSchemaMatchesMigrationsTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

[快照生成器](../euframe-server/src/test/java/com/eypasoft/euframe/IntegrationSchemaSnapshotTest.java) · [测试快照](../euframe-testkit/src/main/resources/euframe-integration-schema.sql)

## 历史数据与恢复

WordPress 迁入的作品、署名、订单、钱包、经验和游客评论归入正式业务表。原作者署名与站内记录所有者分别保留。有凭据的历史事件、期初余额和快照差额分别入账。由外部完成结算的订单保留来源语义。重放通知、发放奖励和新商城自动结算只处理符合当前状态与幂等规则的业务。

`system.data_import_batch` 保存来源哈希、数量和执行时间。含原始订单、支付、账号映射及无法归属事件的资料由工作区外层的私有恢复目录保管。历史合并或回滚只针对原始批次和已经核对的基线，先在独立恢复库比对行数、约束、余额与数据指纹。V51、V99 注释中引用的旧设计文档，其现行规则分别归入[业务边界](architecture.md)和本页。备份及密钥的操作顺序见[运行与恢复](operations/runbook.md)。
