/**
 * 重新生成集成测试的 schema 快照。
 *
 * 用法（在 [Backend]euframe-community 目录下）：
 *   docker exec euframe-postgres pg_dump -U postgres -d euframe_next \
 *     --schema-only --no-owner --no-privileges > /tmp/schema.sql
 *   node euframe-testkit/regen-schema.mjs /tmp/schema.sql
 *
 * 必须清掉两类行——测试容器是 PG16，且 Testcontainers 用纯 JDBC 执行脚本（不是 psql）：
 *   1) `SET transaction_timeout = 0;`  PG17 专有 GUC，PG16 直接语法报错
 *   2) `\restrict` / `\unrestrict`     新版 pg_dump 产出的 psql 元命令，JDBC 认不了反斜杠
 */
import fs from 'node:fs'

const source = process.argv[2]
if (!source) throw new Error('用法：node regen-schema.mjs <pg_dump 输出文件>')

const TARGET = new URL('./src/main/resources/euframe-integration-schema.sql', import.meta.url)
const DROP_LINE = [/^SET transaction_timeout\b/, /^\\restrict\b/, /^\\unrestrict\b/]

const HEADER = `--
-- EUFrame 集成测试用的 schema 快照（仅结构，无数据）。
--
-- 由本地 dev 库 pg_dump --schema-only --no-owner --no-privileges 生成，与 db/migration 的
-- Flyway 版本保持同步。**加了迁移就要重新生成这个文件**，否则 JDBC 集成测试会报
-- relation/column does not exist。重新生成请用 euframe-testkit/regen-schema.mjs。
--
`

// PowerShell's UTF-8 redirection may place a BOM before pg_dump output.
// Remove it before concatenating the dump with the generated header; otherwise
// JDBC sees an invisible character immediately before the first SQL statement.
const lines = fs.readFileSync(source, 'utf8').replace(/^\uFEFF/, '').split(/\r?\n/)
const kept = lines.filter(line => !DROP_LINE.some(pattern => pattern.test(line)))
fs.writeFileSync(TARGET, `${HEADER}\n${kept.join('\n')}`)
console.log(`快照已更新：保留 ${kept.length} 行，清掉 ${lines.length - kept.length} 行不兼容指令`)
