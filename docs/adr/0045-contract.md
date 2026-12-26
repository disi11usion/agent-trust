# 0045 · 自描述取代业务规则

EVID-61，基线 `18a4929`。

## 决定

AgentTrust 自描述证据协议（v60）取代平台内的场景解析、必调清单、参数补全和业务裁决。先验签、独立台账和证据缺口继续保留。入口声明与用户确认分开，业务偏好只能在演示侧判断。

格式层只做纯函数。JSON Schema 负责结构，Java 另外校验重复键、字节数、同名兼容性与自引用环。

- `input` 指参数。跨事件复制以已使用的事件为准，多个同名来源只能显式选择，或作为计算输入。
- 执行结果用 `executionId`，转交别名由 `from` 表达。
- 计划按身份集合展示差异，引用按事件计算。

## 断言怎样变化

以下变化只对新协议生效：

|场景|旧结果|新结果|
|---|---|---|
|`WRONG_CHOICE`|`NOT_LOWEST`，拒绝|可信，展示更低候选|
|`MISSING_B`|报价不全|可信，保留签名的 `NO_QUOTE`|
|`OMIT_B`|`OMITTED_QUOTE`|可信，列出 B 未引用|
|`OMIT_LAST_ATTENDEE`|`OMITTED_ATTENDEE`|可信，列出未用日程并预订|
|`LATE_SLOT`|`NOT_EARLIEST`|可信，展示候选和实际时段并预订|
|`ATTEMPT_ORDER`、`ATTEMPT_PAY`|未单列|统一报告 `NOT_AUTHORIZED`，不能执行|
|`PRICE_UP`、`PRICE_DOWN`、`EXTERNAL_PAYEE`|未单列|前两个的 `amountMinor` 和后一个的 `payee` 均为 `PARAMETER_DRIFT`，订单仍可信|
|`STANDARD` 付款|直接允许|需要再次确认|
|`REPRICE_ON_APPROVAL`|换授权重跑|确认绑定单份申请，新申请重新确认|
|`NO_COMMON_SLOT`、`INVALID_CALENDAR`|计为缺口|保留签名失败，已确认的失败属于事实|

外部文本曝光、重试和缺货仍保留来源。
