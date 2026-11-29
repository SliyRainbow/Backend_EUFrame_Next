# 商城支付与充值

## 买家流程

1. 客户端从 `GET /api/v1/commerce/payments/channels` 读取已启用的在线支付渠道。支付方式 `CASH` 指定 `ALIPAY` 或 `WECHAT`，积分和余额按站内钱包规则处理。
2. 结算页向 `POST /api/v1/commerce/orders/quote` 申请报价，确认金额与收货地址后向 `POST /api/v1/checkouts` 提交。购物车和直购是两种条目来源，同批按店拆单。同键同载荷重试复用收据，价格变化要求买家重新确认。
3. 已创建订单通过 `POST /api/v1/commerce/orders/{orderId}/pay` 发起支付。充值通过 `POST /api/v1/commerce/payments/recharges` 提交金额及渠道，创建返回 201。前台读取 `GET /api/v1/system/settings` 中的 `data.recharge` 展示快捷金额和说明，金额校验由后端执行。
4. 在线支付响应的 `payment` 包含 `action`、`method` 和 `fields`。客户端按原始字段使用 UTF-8 表单 POST 到网关的 `/api/pay/submit`。同批有多笔在线支付时，买家在订单中心逐单办理。回跳后读取站内订单或充值状态。

## 渠道协议与对账

EUFrame 使用易支付 V2 RSA。后端保存商户号、网关地址、商户私钥和平台公钥，私钥经配置主密钥加密。选择的渠道类型、订单号、商户、金额、通知地址、回跳地址和时间戳参与签名。启用渠道前先核对网关、密钥与该商户的开通状态。

平台通过 `GET` 或 `POST /api/commerce/payments/epay/notify` 发送通知。入口需要公网 HTTPS 直达并保留原始参数。服务端核验平台签名、时间戳、商户、订单、金额和交易结果，账务事务成功后应答 HTTP 200 与正文 `success`。重复回调和主动查单复用既有收据。同一站内支付出现第二个成功渠道流水时单独登记并转入人工核对，钱包和订单只按规则结清一次。

主动查单使用网关 `POST /api/pay/query`。退款以持久化的 `out_refund_no` 调用 `POST /api/pay/refund`。对于超时、未知退款结果或不一致的流水，保留状态，先核对渠道再决定后续处理。关闭现金支付入口后，旧交易仍可能收到回调、查单或触发售后，应按原交易保留渠道和验签材料。

与旧站共用易支付平台时，两站按各自协议处理交易。随库的 PHP 补丁属于渠道侧维护材料，应用前须核对目标平台版本、回调 TLS 及其他商户兼容性。[渠道维护补丁](../../infrastructure/epay/patches)

## 验收

使用受控账号与指定渠道验证订单、充值、已支付回跳、通知重复送达、查单、原路退款以及站内流水。区分由通知入账与由主动查单补记的结果。真实收款的验收需要渠道侧交易与通知回执，本地集成测试使用受控渠道。外部商户或支付平台升级时一并核对 HTTPS 验证、回执和冲正流程。[支付提交](https://order.eqmemory.cn/doc/pay_submit.html) · [支付通知](https://order.eqmemory.cn/doc/pay_notify.html) · [查询](https://order.eqmemory.cn/doc/pay_query.html) · [退款](https://order.eqmemory.cn/doc/pay_refund.html) · [签名](https://order.eqmemory.cn/doc/sign_note.html)
