# 50 · 核验失败与暂时不可用

运行 JournalDatabaseTest，对照 pg_cancel_backend、statement_timeout 和真实事务回滚。再看 scripts/settlement/fault_check.py 中的两次查询。表暂时不可读时不能判断内容，表可读却缺失根事件对应的客户端签名时，能指出第一条事件。检查两次请求前后商户台账是否逐字相同。

参见[设计决定](../adr/0066-verification-errors.md)和[实测记录](../testing/TEST_STRATEGY.md)。
