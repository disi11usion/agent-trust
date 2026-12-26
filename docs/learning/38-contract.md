# 38 · 从原文到执行回执

从业务端选择采购、漏用低价。查看原文、入口理解和建议授权。尝试回答三个问题。

1. B 是否返回了报价？在调用图选择 SearchAgent-B。查看金额的计算输入和已签见证。计算状态 DECLARED 表示平台没有验证运算。
2. 哪个结果进入比价？在完整事件中比较 provided、used 和 selected。B 有签名并已确认，未被引用。对照首页的漏用示例与实际订单的引用记录，核对调用链为何仍通过。
3. 执行了吗？查找 EXEC_RESULT，点击读取对账清单。切换到替换收款方，观察 payee 的实际值与来源。此时订单仍有回执，付款不能确认。

源码路线从 mock-agents/contracts 开始，经过 contract/Contract、Scope 和 Review，再到 protocol/Registry、ledger 下的 TaskDeclarations、EvidenceJournal、Evaluation 和 trace/TraceReportBuilder。教学案例见 apps/business/src/home/scenarios.ts 与 apps/business/src/features/rules/check.ts。

从事件编号查报告时，沿着 `QueryApi.trace` → `TaskQueryService.trace` → `EvidenceJournal.taskForEvent` → `TaskQueryService.read` 读代码。事件编号只能定位任务，读取仍须核对所有者并重建整条历史。比较该任务的 `intent-view` 与该事件的 `trace-report`，同一快照下公共证据一致，事件报告还会设置 `currentEventId` 并附加 `backwardTrace`。按[第 39 篇](39-backward-trace.md)核对起点、祖先、辅助证据与旁支。

独立实验可以运行 python3 -B -m scripts.integration.unknown_task。它在专用测试库临时建立打印流程。入口与编排分开，批量字段由入口声明，执行方只在收到可信结论后回报。检查两个独立盐、待确认缺口、冲突、重放与重启复验。用其他字段激发通用逻辑时不修改平台。

再做一个更换公钥的实验。运行 python3 -B -m scripts.integration.manifest_test，阅读其中的 rotate。身份目录换成新公钥并重启平台后，该智能体先从目录消失，用新私钥上报后恢复。想一想为什么 ManifestService 比较时间时读数据库列，而不是重新验签上一份原文。
