# 开发前置要求

新增或修改功能前，阅读 [开发规范](docs/DEVELOPMENT_GUIDE.md)、[数据库规范](docs/DATABASE_CHANGE_GUIDE.md) 和 [事务边界](docs/TRANSACTION_BOUNDARIES.md)。对现有架构的判断以代码/迁移/测试为准，已知限制见 [缺陷台账](docs/ARCHITECTURE_DIAGNOSIS.md)。

每次变更必须明确领域归属、输入输出契约、对象权限、事务与失败语义、容量上限。不得扩大应用层到适配器的反向依赖，不能修改已执行的迁移，不能通过放松架构测试使构建通过。涉及数据库时审查范式、主外键、唯一/CHECK 约束、索引与删除策略。

后端运行 `mvn -B clean verify`（validate 阶段先跑 Checkstyle，规则见 `config/checkstyle/checkstyle.xml`，有违规构建即失败；本机临时跳过加 `-Dcheckstyle.skip`，提交前必须通过），依赖变化另外执行有效漏洞扫描；接口变化同步前端及契约测试。事务/并发/SQL 使用真实数据库验证，安全注解使用实际 Spring 代理验证；不可只靠 Mock 宣称通过。

提交说明包含变化原因、行为、兼容性、测试和限制。未完成事项进入台账，附证据和关闭条件；不得将临时数据库、凭据、构建产物或原始测试日志提交。
