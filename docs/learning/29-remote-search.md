# 29 · 远程报价为什么还要核对

按 [本机演示](../../mock-agents/README.md) 构建后，在仓库根运行 `python3 -B scripts/search-test.py`。所有数据均为临时测试数据。

1. 对照 Java EnvelopeTest 与 Rust shared_raw_bytes。两边读取同一份中文样例，包含空格和结尾换行。接收方先验签原始字节，换成另一种签名类型也会失败。
2. 在 ApprovalRoundTest 中观察原授权已撤销、版本二搜索还在等待的时刻。此时另一条连接能撤销版本二。首次认领和完成签名仍在。即使版本二的租约过期，传入 version=2 的 confirm 或 recover 也会被拒绝。重试审批只能向 approve 提交原申请和摘要。
3. 对照 ticketDigest 与 envelopeDigest。前者指向派工 payload，后者指向结果信封原文。脚本用 B 的真实测试密钥签出一份错误价格，当前平台应记录 MERCHANT_CONTENT。改用 A 的密钥则是 AGENT_KEY。前者签名正确，内容仍然不符合独立商户的回执。
4. 让 B 收到派工后断开响应，观察平台先查 GET。再终止平台，保持角色进程运行。重启后原尝试可查时，不产生 RETRY。关掉 C 则只有两条 C 的 UNKNOWN，不能从本地目录补报价。
5. 最后只给新 JVM 角色公钥及平台公钥。先复核原报告，再在隔离测试 schema 给信封末尾加一个空格。JSON 内容等价，原始摘要已经不同，缓存命中也要拒绝复验。

DIST-43 的旧记录使用平台模拟目录核对报价。DIST-44 起还要核对独立商户回执，见 [ADR 0030](../adr/0030-merchant-reconciliation.md)。
