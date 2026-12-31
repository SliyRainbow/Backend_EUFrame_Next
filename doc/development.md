# 开发与验证

使用 Java 21、Maven 和可用的 Docker daemon。后端质量脚本和媒体网关可使用 Node.js 22 或更高版本，Nuxt 的 Node 版本及依赖以配套仓库的 `package.json` 和锁文件为准。以下命令以所在仓库根目录为工作目录。

## 后端改动

构造器注入依赖，控制器负责协议、输入和授权入口，用例负责事务与业务规则。跨模块公开契约保持与 Web、JPA 无关。事务中的读写、远端调用、并发重试、账号切换后的状态归属都按真实调用链设计。命名使用所属业务的术语，注释说明不变量、事务范围和例外。数据库结构变更遵循[迁移流程](database.md)。

```sh
mvn -B --no-transfer-progress verify
```

该命令运行 Checkstyle、单元测试、真实持久化与 HTTP 集成测试、架构及依赖边界检查并打包。testkit 用临时容器和独立数据库复用基线镜像。容量测试可另加 `-Deuframe.capacity=true`，实际推荐离线评估和迁移快照生成分别使用自己的显式入口。区分启用、跳过和实际通过的用例。[中间件与镜像缓存](operations/middleware.md)

在 IDE 中使用 Maven 构建并运行 `EuframeApplication` 时，`generate-resources` 阶段会把公开 OpenAPI 文件复制到服务模块的 `target/classes/api/`。编辑契约后重新运行该阶段即可刷新类路径资源。

## 接口与跨端改动

1. 对照 [API 规范](api/README.md) 确认 HTTP 方法、路径、成功表示、错误码和允许的调用方。修改公开目录时同步维护 OpenAPI。需要有意修改接口台账时运行下列第一条命令，审阅 TSV 差异后执行正常校验。
2. 两仓并排检出（默认 `../Frontend_EUFrame_Next`）、前端已按锁文件安装依赖（确保存在 `node_modules/typescript`）时，使用静态审计检查 Nuxt 调用路径、可解析的方法和响应表示。可通过命令行参数或环境变量 `FRONTEND_REPO_DIR` 覆盖前端仓库路径（优先级：命令行参数 > `FRONTEND_REPO_DIR` > `../Frontend_EUFrame_Next`）；CI 中由 `.github/workflows/api-contract-audit.yml` 自动执行，并在 `.github/workflows/browser-integration.yml` 安装浏览器前作为快速前置门禁。
3. 前端分别运行 `npm run lint`、`npm run typecheck`、`npm run test:unit` 和 `npm run test:e2e`。真实联测由后端生成可丢弃的数据库、账号、媒体和消息服务。测试材料的存储位置通过正式管理接口注册。

```sh
mvn -B -pl euframe-server -am test "-Dtest=ApiContractInventoryTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Deuframe.api.update-contract=true"
mvn -B -pl euframe-server -am test "-Dtest=ApiContractInventoryTest,ApiPlatformHttpIntegrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"
node tools/audit-api-callers.mjs
mvn -B test "-Dtest=LiveBrowserSmokeIT" "-Dsurefire.failIfNoSpecifiedTests=false" "-Deuframe.frontend=/absolute/path/to/frontend"
```

`-Deuframe.browser-spec` 可选择逗号分隔的 Playwright 规格文件。论坛先审后发通过独立的 `forum-governance.spec.ts` 运行。小说电子书（EPUB / TXT）导出由纯 Java 原生实现，无需外部转换进程。外部 QQ 人工授权、真实渠道资金清算和指定 R2 桶的验证使用各自环境。业务回归重点包括作品修订与稳定子项、账号切换、浏览历史清理、购物车竞争结算、支付回执重放、论坛编辑回读、私信回执和断线重连。

2026-11-30 的业务回归基线为后端 2,620 项通过、5 项条件跳过，容量演练另行通过。Nuxt 的 3,391 项单元、组件及页面测试、522 项常规浏览器测试和 48 项真实后端桌面及手机场景通过。后续变更以相应源码运行得到的报告为依据。

## 版本与依赖门禁

```sh
node --test tools/dependency-exposure.test.mjs
mvn -B org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom -DincludeTestScope=false
node tools/audit-maven-sbom.mjs
```

依赖审计应在 `verify` 之后执行。OSV 公告按精确组件版本核对，适用性评估需要对应测试证据、到期时间和修复条件。扫描失败与证据缺失会使门禁失败。[CI 配置](../.github/workflows/quality.yml) · [适用性评估](../config/dependency-exposure.json)

## 文件归属

`doc/` 保存维护文档和接口契约，`tools/` 保存质量检查，`config/` 保存静态规则。模块的 `src/test` 和 testkit 的 SQL、媒体、Dockerfile 是可复验的输入。Maven 的 `target/` 可重新生成。上传目录、运行密钥、数据库持久卷和备份按业务数据管理。
