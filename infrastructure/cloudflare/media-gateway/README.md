# EUFrame R2 Media Gateway Worker

私有 R2 的品牌域名读取网关：`bucket.eqmemory.cn -> Worker -> R2 Binding`。

本目录当前只提供实现和本地测试配置，尚未执行线上部署。签名方是 Spring Boot
`WorkerGatewaySigner`；Worker 与 Java 使用同一 HMAC v1 协议和 secret。

## 本地

```bash
cp .dev.vars.example .dev.vars
# MEDIA_GATEWAY_TOKEN_SECRET 必须与 Spring Boot 环境变量一致
npm ci
npm test
npm run dev
```

Spring Boot 需要以下环境变量（密钥不进入数据库）：

```text
MEDIA_GATEWAY_AUDIENCE=bucket.eqmemory.cn
MEDIA_GATEWAY_TOKEN_KID=v1
MEDIA_GATEWAY_TOKEN_SECRET=<标准 Base64 编码的至少 32 个随机字节>
```

后台 `storage_config` 只保存 `mediaDeliveryMode=worker-gateway` 和
`workerGatewayBaseUrl=https://bucket.eqmemory.cn`。

## 实际发布（维护窗口执行）

1. 从 R2 公共桶解绑 `bucket.eqmemory.cn`，关闭 r2.dev。
2. `npx wrangler secret put MEDIA_GATEWAY_TOKEN_SECRET`
3. `npx wrangler deploy`
4. 验证 GET / HEAD / Range / CORS。
5. 后台设置 `mediaDeliveryMode=worker-gateway`；保留 `s3-presign` 作为可切换回退。

不要在公共域名解绑前部署同名 Worker Custom Domain；也不要在未完成验证时关闭 S3 fallback。
