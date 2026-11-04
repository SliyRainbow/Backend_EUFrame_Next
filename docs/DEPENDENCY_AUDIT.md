# 生产依赖审计

CI 在完整 Java 验证后生成 CycloneDX SBOM，通过 OSV 查询全部生产依赖。
扫描失败、依赖未解析或有未处置公告时构建失败。原始匹配与公告详情保存在
`target/osv-audit.json`，随工作流上传，不把完整报告提交仓库。

2026-11-05 复核将 Jackson 更新到 2.21.8、jsoup 更新到 1.23.2、RabbitMQ Java 客户端更新到 5.37.0。
Spring Framework 6.2 在 Maven Central 的最高版本仍为 6.2.19；不能将 Spring 7 单独混入 Boot 3.5。
后续迁移到受支持的新主版本需要单独验证兼容性。

## 两项有条件的“不受影响”评估

以下判断依据 OSV 收录的公告触发条件和本项目的实际功能，并非声明依赖本身已经修复。
适用范围严格限定为 `org.springframework:spring-webmvc:6.2.19`。

| 公告 | 必需触发条件 | 当前应用及自动检查 |
| --- | --- | --- |
| [CVE-2026-47884 / GHSA-pc63-qcmh-9cmg](https://spring.io/security/cve-2026-47884) | XsltView、通配路径视图映射及隐式视图名称 | 应用 HTTP 路由直接写响应体；没有 XSLT 视图/解析器 Bean；ArchUnit 禁止生产代码依赖 XSLT 视图包。 |
| [CVE-2026-47890 / GHSA-j9f9-w8pj-32f8](https://spring.io/security/cve-2026-47890) | 通过 SSE 渲染视图片段 | 实时通信使用 STOMP；ArchUnit 禁止生产代码依赖 SseEmitter 和 FragmentsRendering；真实应用上下文检查 HTTP 路由不渲染视图。 |

评估保存在 [dependency-exposure.json](../config/dependency-exposure.json)，最迟须在 **2027-02-02** 复核。
审计脚本要求 `MvcDependencyExposureTest` 和 `SessionHttpIntegrationTest` 的对应 Surefire 用例已执行，
且所在套件无失败、错误或跳过。原始 Spring 匹配依然写入审计报告，同时列出评估依据。
缺失证据、过期评估、版本变化或任何其他公告均不能沿用该结论。

引入视图、SSE 或相关动态配置前，先升级至修复版本并移除对应评估；不能删除防护测试以通过构建。
复核时重新阅读公告和应用代码，不可只顺延日期。完整命令：

```sh
mvn -B clean verify
mvn -B org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom -DincludeTestScope=false
node --test scripts/dependency-exposure.test.mjs
node scripts/audit-maven-sbom.mjs
```
