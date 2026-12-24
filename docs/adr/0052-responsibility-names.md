# 0052 按职责命名协议实现

EVID-67。旧协议已在 [EVID-65](0049-retirement.md) 退役。Java 类型名按[实际职责](../architecture/SYSTEM_ARCHITECTURE.md#边界)命名。按事件查任务移到 EvidenceJournal，AuthorizationRepository 只负责保存授权和对应的契约快照。

版本仍由报文中的 `protocolVersion`、自描述的 `protocolVersions` 和签名及存储使用的 `agent-trust-60` 标识。类名不参与报文或摘要计算。保留 Flyway 历史、升级测试和独立的原始字节验签样例。

删除两份依赖旧事件结构的查询计划脚本。当时的重建查询在 `EvidenceJournal.EVENTS`，现已按 [ADR 0059](0059-jdbc-boundaries.md) 移到 `sql/evidence/history.sql`，已有测量见[数据库设计](../database/DATABASE_DESIGN.md)。结算消息的类型检查复用 Java 和 Rust 共用的 15 份协议样例，订单凭证的角色检查归入调用凭证测试。跨进程测试统一使用测试库的临时 schema。
