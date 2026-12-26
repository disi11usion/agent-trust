# 52 · 当前契约与历史契约

运行 python3 -B -m scripts.integration.contract_switch。先给 MEASURE.value 签一张整数票据，再把 current 切到文本版本并重启。对照旧票提交文本失败、提交整数成功和新任务提交文本成功三步。最后切回整数，比较两份事件报告中的授权和原件。

参见[设计决定](../adr/0068-contract-revisions.md)和[实测记录](../testing/TEST_STRATEGY.md)。
