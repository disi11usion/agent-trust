# 0052 · 按职责命名协议实现

EVID-67。旧协议[退役](0049-retirement.md)后，类名只表达[职责](../architecture/SYSTEM_ARCHITECTURE.md#平台模块)。按事件找任务归 `EvidenceJournal`，保存授权及快照归 `AuthorizationRepository`。

版本由报文、清单和签名域标识。类名不参与摘要计算，因此改名无需重签，也不修改 Flyway 历史。保留原始字节验签样例和跨进程复验，SQL 归属见 [0059](0059-jdbc-boundaries.md)。
