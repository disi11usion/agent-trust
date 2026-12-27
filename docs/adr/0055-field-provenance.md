# 0055 · 分开表达字段的产生方式、传递核对和来源

EVID-70。搜索结果与调用参数一致，商品原价与工具回执一致，都可能显示 `VERIFIED`。前者只能追到调用方，后者有独立签名。

复验时，`FieldProvenance` 复用历史契约和 `CallResults.Inspection`。用 `origin` 说明产生方式，`state` 核对当前一跳，`provenance` 定位能证明的来源。复制和选择须解析出唯一实际字段，且转交一致，才能继承来源。计算停在声明者，外部文本不会因复制变成见证。

每个字段按需解析一次。缺口和预期来源分开保留，敏感标记沿显式引用传递，只在报告副本中隐藏值。见[字段来源](../protocol/TRACE_REPORT.md#字段来源)和[必要转交修订](0063-transfer-integrity-and-historical-projection.md)。
