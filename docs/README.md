# 项目文档入口

以下是当前维护的文档。历史审查、重复方案和旧结构快照已移出项目目录，避免把过期结论作为开发规则；依据始终是用户业务、源码、正式迁移和可重复测试。

| 要解决的问题 | 文档 |
| --- | --- |
| 新成员先读什么、如何实现与测试 | [开发规范](DEVELOPMENT_GUIDE.md) |
| 模块归属、允许依赖、架构/模型选择 | [模块边界基线](MODULE_BOUNDARY_BASELINE.md) |
| 五品类、统一创作者、未来商户的业务语义 | [业务与模块适配](BUSINESS_MODULE_FIT.md) |
| 接下来按什么顺序优化、当前已实施什么 | [架构路线图](ARCHITECTURE_ROADMAP.md) |
| 缺陷是否已修、还有哪些验收缺口 | [缺陷台账](ARCHITECTURE_DIAGNOSIS.md) |
| 表结构、索引、Flyway 和测试快照怎么改 | [数据库变更规范](DATABASE_CHANGE_GUIDE.md) |
| 事务边界和提交后副作用 | [事务规则](TRANSACTION_BOUNDARIES.md) |
| 媒体崩溃补偿与恢复不变量 | [媒体恢复设计](MEDIA_RECOVERY_DESIGN.md) |
| 配置哪些有效、哪些只是展示/计划 | [策略与取舍](POLICY_AND_ARCHITECTURE_DECISIONS.md) |
| 启动、密钥、部署、备份和故障处理 | [运行手册](OPERATIONS_RUNBOOK.md) |

目录用途：

- scripts：实际启动/漏洞扫描命令，README 和 CI 使用。
- infrastructure/cloudflare/media-gateway：可选私有 R2 网关，与后端 WorkerGatewaySigner 协议对应。
- euframe-server/src/test/resources/architecture：构建读取的模块依赖规则，不进入生产包。
- target：Maven 自动生成，可清理；打包/验证会重新生成。
- 配套前端 app/public/server 是应用；scripts 是构建/维护工具；tests 是回归。缓存与报告可清理，首次 lint 自动生成 Nuxt 配置。

不要将目录数量、架构名称或通过测试数量写成“已达到企业级”的依据。生产容量、可用性、恢复指标要有单独验收结果。
