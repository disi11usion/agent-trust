# 0045 自描述取代业务规则

EVID-61。基线 18a4929 未包含设计稿，取用户提供的同基线附件。AgentTrust 自描述证据协议（v60）取代 ADR 0039 至 0042 中的平台场景解析、必调清单、参数补全和业务裁决。保留先验签、独立台账和证据缺口。入口声明和用户确认分开。业务偏好只能在演示侧判断。

逐项改变旧断言（仅对新协议生效）

- WRONG_CHOICE 从 NOT_LOWEST 拒绝改为可信，展示更低候选。
- MISSING_B 从报价不全改为可信，保留签名 NO_QUOTE。
- OMIT_B 从 OMITTED_QUOTE 改为可信，列出 B 未引用。
- OMIT_LAST_ATTENDEE 从 OMITTED_ATTENDEE 改为可信，列出未用日程并预订。
- LATE_SLOT 从 NOT_EARLIEST 改为可信，展示候选和实际时段并预订。
- ATTEMPT_ORDER 和 ATTEMPT_PAY 统一报告 NOT_AUTHORIZED，不能执行。
- PRICE_UP、PRICE_DOWN 的 amountMinor 及 EXTERNAL_PAYEE 的 payee 均为 PARAMETER_DRIFT，订单仍可信。
- STANDARD 付款从直接允许改为再次确认。REPRICE_ON_APPROVAL 从换授权重跑改为确认绑定单份申请，新申请重新确认。
- NO_COMMON_SLOT 和 INVALID_CALENDAR 的签名失败保留，已确认的失败从缺口移至事实。曝光、重试和缺货仍保留来源。

格式层只做纯函数。JSON Schema 负责结构，Java 另校验重复键、字节数、同名兼容性与自引用环。input 指参数，跨事件复制以已使用的事件为准，多个同名来源只能显式选择或作为计算输入。执行结果用 executionId，转交别名由 from 表达。计划按身份集合展示差异，引用按事件计算。
