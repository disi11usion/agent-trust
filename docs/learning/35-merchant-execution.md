# 35 · 一笔付款为什么有两份证明

拿一笔 48600 分的采购做实验。平台给商户的结论能回答“本次申请是否满足授权”，商户签发的回执才能说明“商户声称已经执行”。两份证明来自不同密钥，也可能相隔很久才出现在同一张图上。

## 从付款追到报价

按[测试记录](../testing/TEST_STRATEGY.md#evid-58)准备本地环境，运行 `python3 -B scripts/settlement-scenarios.py cases`。先找 STANDARD，再读以下三处。

1. 在 [场景对照](../../scripts/settlement-scenarios.py) 的 phase 中沿 amountMinor 路径找到带商户签名的报价。45000 分加 4000 分运费，减 400 分折扣，得到 48600 分。付款引用订单执行编号，只有一份申请不足以证明订单存在。
2. 在 [签发逻辑](../../backend/src/main/java/com/agenttrust/remote/ConclusionIssuer.java) 中比较历史评估和当前运行检查。用户的付款确认固定申请和参数。商户拿到的结论最多有效两秒，重放同一请求不能续期。
3. 在 [商户台账](../../mock-agents/merchant/src/settlement/ledger.rs) 找到写前检查和 sync_all。接着看 [接收逻辑](../../backend/src/main/java/com/agenttrust/remote/SettlementService.java)。平台用原结论摘要和商户声明的执行时刻验收，然后给原始回执签收。图中的 observedAt 可能比 executedAt 晚。

## 让证据迟到

运行 `python3 -B scripts/settlement-faults.py late`，脚本会实际等待凭证过期。先签发再撤销时观察 possiblyExecuted。即使结论过期，商户也可能已在有效期内写盘。在隔离上报期间查清单得到 PLATFORM_MISSING，补报后变为 MATCH，afterRevocation 保留到达顺序。只读对账不会凭清单补写事件。

运行 `python3 -B scripts/settlement-faults.py concurrency`。把 32 个相同调用凭证换为 32 张不同的调用凭证，付款仍然只有一笔。原因可以从 [并发合并](../../mock-agents/merchant/src/settlement/flight.rs) 和台账的唯一性检查分别找到。前者减少同时在途的查询，后者在进程重启后仍然有效。

最后问自己，如果商户隐瞒了回执，也从签名清单中删掉这一行，平台还能证明什么？它只能证明签发过结论，并指出回执缺失。
