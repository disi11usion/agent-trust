# 51 · 智能体公钥退役与复验

先看 RegistryTest 中同一信封命中缓存后分别用 99、100 和 101 毫秒复验的结果。再执行 python3 -B -m scripts.integration.key_retirement。观察新签名对新任务生效，旧任务在只读进程仍可重建。把退役点设在收款回执采集的那一毫秒时，复验会指向该回执，商户自报的执行时间不改变边界。

参见[设计决定](../adr/0067-key-retirement.md)和[实测记录](../testing/TEST_STRATEGY.md)。
