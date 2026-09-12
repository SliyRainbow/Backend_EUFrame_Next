# EUFrame NEXT 数据库变更规范

## 当前结构

当前数据库由 Flyway V1–V40 管理，包含 identity、growth、ledger、content、interaction、collection、forum、moderation、message、system 十个业务 schema。`docs/database-schema-2026-09-10.json` 是只读结构快照，只用于审阅和对比，不是运行时 schema 的替代品。

## 新表设计

先写业务不变量，再写表。每张表至少明确：主键、创建/更新时间、删除策略、状态枚举、版本或幂等字段、所属 schema、引用关系和查询入口。

- 主表保存稳定事实，扩展表保存类型特有字段。
- 多对多关系使用独立关联表，不在 JSON 数组里保存可查询关系。
- 金额使用 `numeric` 或最小货币单位整数；时间统一使用 `timestamptz`。
- 状态字段使用 CHECK 约束或数据库枚举约束，禁止依赖字符串约定。
- 跨 schema 外键需要说明删除策略；同一 schema 的实体引用原则上必须有 FK。
- 软删除字段必须与唯一索引、公开查询条件和恢复策略一起设计。

## 索引设计

索引顺序按查询谓词和排序决定。游标分页通常使用 `(过滤列..., 排序时间, id)`；只取公开数据时使用部分索引。每个新增索引都要提供对应 SQL 和 `EXPLAIN (ANALYZE, BUFFERS)` 结果。

不要为每个字段单独建索引，不要仅凭测试数据的 `idx_scan=0` 删除索引。索引会增加写放大、vacuum 成本和备份体积；大表上线前必须用接近生产规模的数据验证。

## Flyway 流程

1. 检查迁移目录后使用下一个未占用版本号，例如 `V41__describe_actual_change.sql`；这只是命名示例，本批未新增迁移，弹幕分页复用已有索引。
2. 只追加迁移，不修改已经提交并可能执行过的脚本。
3. DDL、数据修补和索引变更写清楚锁和耗时风险。
4. 为迁移添加集成测试，覆盖空库、已有数据和重复执行保护。
5. 运行 `DatabaseMigrationTest`、`DatabaseBaselineConsistencyTest` 和受影响模块的 JDBC 集成测试。
6. 生产发布前检查 checksum、备份和回滚方案。

## 查询规范

- 所有用户输入都通过命名参数绑定。
- `ORDER BY` 只能从枚举映射到固定 SQL 片段。
- 公开列表必须有上限；后台列表也必须限制单页大小。
- 避免 `OFFSET` 深分页；优先使用稳定游标。
- 读多表数据时先确定 projection，避免返回 `body_html`、密码哈希或无关大字段。
- 写入统计值时说明是否实时、最终一致或定时刷新。
- 任何 `FOR UPDATE` 都必须有明确锁顺序和事务边界，避免死锁。

## 审查清单

- 是否破坏第三范式或引入无法重建的派生数据？
- 是否补齐主外键、唯一约束、CHECK 和必要索引？
- 删除用户、文章、订单时是否会产生悬空引用？
- 查询是否会全表扫描、返回无限结果或重复 COUNT？
- 迁移是否可观测、可重试、可在 preview 验证？
- 是否同步更新 Java projection、TypeScript model、契约测试和架构文档？
