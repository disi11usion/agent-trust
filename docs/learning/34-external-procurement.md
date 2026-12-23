# 34 · 从用户凭证追到下单申请

先读 [ADR 0040](../adr/0040-external-procurement.md) 与[第一步配对实验](33-evidence-intake.md)。版本 57 的实验止于申请。当前平台还会接收商户执行回执。以下实验使用真实的 Java、Rust 进程和本机测试库，只有业务数据和身份是模拟的。

## 在同一个任务里看三种签名

1. 查看 ExternalMandates.confirm。平台锁任务，先确认用户身份、原始请求、意图和 ROOT，再签发有效期 60 秒的 mandate。重复确认会返回同一份原文。试着对照脚本 settlement-scenarios.py 中的两次确认，不要把凭证打印到日志。
2. 在工作台 submitMandate 中找到 Base64 解码。浏览器把原始字节交给本机编排进程。202 表示已受理。编排进程在 RUN_DIR 里只记已用凭证编号，重启不会续跑。
3. 在 orchestrator/src/exchange.rs 中看一次调用。编排方签名登记，平台返回 call-ticket。每个角色验签再检查收件人、参数摘要和期限。搜索角色向商户转交相同凭证，收到商户签名回执。
4. 在 agent/src/registered.rs 中看结果的两个去向。被调用方先向平台提交 agent-result，验证平台的 result-receipt 后才返回编排方。编排方核对角色签名与平台收据，再向平台交 ACK。中间丢包时平台可能已经有结果，却没有 ACK。
5. 回到 Java 的 TraceService.history、ExternalRun 和 TraceReconstructor。状态从已核验记录读取。对照 run.outcome、run.gaps 和 run.assessment，可以区分“编排方说完成”“证据齐全”和“下单申请符合要求”。本步没有向商户签发可执行结论。

## 四个可复现实验

在项目根目录按[测试记录](../testing/TEST_STRATEGY.md#当前程序与历史基线)先构建，再逐个运行。

|脚本|观察点|
|---|---|
|scripts/settlement-scenarios.py|同一种采购输入跑两个独立 JVM，检查下单评估三元组。缺货时第二个 PLAN 的 DATA 同时指向第一个计划和带商户回执的无货事件。并行询价的完成顺序可以不同|
|scripts/external-evidence-test.py|模拟不可信编排方漏用 B、改价或只声明完成，实际角色照常签名。先看平台如何指出缺口，再看签名为什么不能证明选择正确|
|scripts/external-faults.py|角色停机、结果丢失、撤销与强杀。使用原防重目录重启编排进程，凭证到期后图显示中断，事件数不会因刷新而增长|
|scripts/e57-browser.py|用历史 e59ae39 的平台和角色，在 Chrome 上确认、补充确认、撤销并等待中断。在窄屏石墨主题里重新查看 v1，目标仍是 v1 申请，快照摘要已经包含 v2 的历史|

用 scripts/external-switch-test.py 从历史版本 57 原地升级。检查新 JVM 能否重建同一张图和报告，并拒绝继续确认。当前平台只签发采购 58 和排期 59 的凭证。
