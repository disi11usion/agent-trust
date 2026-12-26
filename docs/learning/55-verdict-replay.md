# 55 · 同一申请为什么有三种结论

打印申请尚未确认返回时，平台只看到了部分证据。后来收到确认，执行方查询通过。再后来出现冲突。直接拿今天的状态重算，无法解释中间那张回执。

```mermaid
sequenceDiagram
    participant E as 执行方
    participant P as 平台
    participant D as 事件日志
    E->>P: 查询申请
    P->>P: 按指定时间执行有序检查
    P->>D: 写入规则、检查记录、原始答复与检查点
    P-->>E: 签名结论
    D-->>P: 一致快照
    P->>P: 全量复验后逐前缀重算
```

原来的 ExecutionBindings 已能找回精确答复。现在从 `ledger/ExecutionSettlement.process` 读到 DecisionEngine.evaluate，再看 VerdictReplay.project。规则定义和参数摘要在 VERDICT 的 input_summary，原结论保留在 signed_reply。TaskHistory.advance 遇到 AUTHORIZE 才切换冻结契约和范围。每次停在目标前，使用签发时间。

**实测**　运行 `python3 -B -m scripts.integration.unknown_task`。事件 9、11、14 依次为 INCOMPLETE、VERIFIED、EXECUTION_CONFLICT，回执引用 11。旧记录显示 LEGACY_UNBOUND。未知引擎和不可得规则分别显示，签名或快照损坏直接拒绝报告。

**面试追问**　只保存规则版本号够吗？版本名无法说明执行顺序、阈值和跳过项。快照能解释判定依据，不能证明业务参数本身合理。单独出示结论信封也无法证明检查轨迹。
