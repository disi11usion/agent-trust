# 20 · 模型能否改变硬拒绝？

从 AnalysisIsolationTest 开始。取 OMIT_B 的拒绝申请，记录重建报告、订单和付款行数，调用分析后再逐一比较。建议会落库，报告完全相同，订单和付款仍为零。

读 ReviewAdvisorTest，逐个尝试伪造 ALLOW、额外字段、重复键、枚举越界和超时。即使模型挑了合法的 DECISION，也只是建议查看裁决。分析类没有执行工具。再读 AnalysisService 的 NEVER 传播方式，沿调用栈找出两个短事务的终点与模型等待的位置。见[接入设计](../architecture/AI_INTEGRATION.md)。
