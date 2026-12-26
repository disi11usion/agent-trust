# 53 · 授权、执行与对账状态

先查看 scripts/settlement/verdict_binding.py 的 earlier_verdict。执行方先拿到两份可信结论，撤销后再获得否定结论，补交的回执却引用第一份。按摘要找执行依据，再比较收件顺序与报告执行时间。运行 python3 -B -m scripts.integration.reconciliation，对照没有配置、对方停机和身份不匹配时的提示。

参见[设计决定](../adr/0069-status-semantics.md)和[实测记录](../testing/TEST_STRATEGY.md)。
