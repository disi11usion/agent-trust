# ADR 0028 · 采购首次确认的短事务

2026-12-22，DIST-42。仅覆盖本地确定性只读商品查询。保持 HTTP 路由和领域标识不变。

## 基线核对

对照 main f8eb4b1，设计第 2 节的主路径成立。以下细节影响实现。

- RUNNING 在 TaskHistory 的实际文案是“待执行”，采购中对应待付款。只增加 AUTHORIZED 的“执行中”。
- ConfirmationRecovery.run 的 events(id, 1) 只取首事件。真正要求整段只有 ROOT 的是 TaskWorkflow.confirm。已完成的签名结果走 RecordedOutcome，不能重跑当前规则。ApiExceptionHandler 只显式序列化 RULES_CHANGED，还需为 IN_FLIGHT 和 REVOKED 输出 code。
- GraphValidation 已允许 Gateway 从受理写 REVOKE，也允许 FAILURE 后 RETRY。错误类型和次数只在采购校验中收紧。保留排期版本，采购升为 procurement-rules-2。已签旧前缀保持原义，未完成旧规则拒绝执行。
- 原 TIMEOUT 仅在 RETRY_A 的首次 A 搜索触发重试。库存探测先单独查 A，NO_STOCK 后重规划。MockCatalog 依赖内存首调标记，重启时必须从已签 RETRY 判断是否跳过首次超时。

## 提交边界与备选

1. REQUIRED 短事务锁任务，核对主体、输入、ROOT、规则、意图和时效。沿用 [0011](0011-signed-call-starts.md) 的独立认领和开始日志，先认领再授权、规划、受理、派工。未提交 ROOT 的原同事务例外保留。认领随主事务回滚会留下无主开始记录。提交 AUTHORIZED 必须有 PENDING。
2. 沿用 [0023](0023-query-boundary.md) 一次性派发，在受理事务消耗 writer 资格，只带不可变查询和一次性批次出事务。提交失败不运行。虚拟线程并行等到本轮截止，按受理顺序收集。禁止复用历史对象派发。拒绝在长事务内挂起等待，挂起仍占连接。已有测试的外层事务会合并 REQUIRED，不能作为释放证明。
3. 每轮重新锁任务，验签认领、事件、独立开始，核对用户、规则、授权快照及有效性、租约、派工和尝试。运行表不授予任何权限，和签名历史不一致即拒绝。按签名场景、计划、尝试和已提交返回推导后续。全部结果与下一轮派工同提交，或在本事务完成比价、申请、网关重建、裁决、订单、执行结果、后续申请、状态和完成签名。付款仍需独立请求。补充确认和排期不拆。
4. V12 以任务、尝试为主键。每轮以数据库时钟给出 2 秒截止和截止后 10 秒租约，持有者为每次执行随机 UUID。短事务内锁定并复核，过期或被替换的执行者不能续写。普通同参请求释放连接后每 50 ms 再查；显式恢复使用 SKIP LOCKED，遇锁或有效租约立即 409 IN_FLIGHT，不能首次认领。不同参数、主体或坏签名仍拒绝。
5. 扩展 [0013](0013-confirmation-recovery.md)。首提交前退出保留 ROOT 和独立日志，原参可重新确认。提交后退出必须等租约过期，接管者把每个悬空尝试记 UNKNOWN 和 FAILURE/RESULT_UNKNOWN，覆盖状态显示 UNKNOWN。每个原始 ACCEPT 共用一次重试预算，沿 RETRY_OF 新建尝试。重试再未知即 FAILED 并签完成，不发第三次。终态提交后只重放。外部写入没有幂等与查单协议时禁止这样恢复。
6. 替代 [0027](0027-slow-search.md) 的长锁。以任务行锁确定提交顺序。撤销先提交时同事务撤销授权、写 REVOKE、取消等待派工和任务、释放租约。迟到批次仅在对应取消行记录摘要、时间和原因，先提交摘要再返回 409 REVOKED。已下单则仍保留订单，撤销阻止后续付款。过期任务不能凭租约重新授权。

## 旧测试断言迁移

- SlowSearchTest 原外层事务人为保持锁，撤销必须等锁、等待中仍待确认及必有一笔订单仅对旧边界成立。改为真实入口，等待时已授权，撤销在放行前完成，零订单零付款，单独验证下单先提交的原断言。
- CrashRecoveryTest 通过 RecoveryProcess 的 IN_TOOL 直接调用通用 run，绕过采购入口。改用包内测试桥。AUTHORIZED 注入点在授权事件插入时，仍只有 ROOT。IN_TOOL、QUOTES_RETURNED 和 ORDER_BEFORE_COMMIT 均已提交规划与两次搜索受理，规划已完成，搜索未完成。最后一种另有三条独立的未完成开始。RecoveryInspection 逐项核对前缀、授权、派工、缺口及台账，保留提交前后付款断言。新增重试和重规划提交点。
- CrashPoint 原来的 B 返回回调对所有场景都要求已有 A、B 报价。新增 RETRY_COMMITTED 的 A 首次明确超时，此时只有 B 返回，必须精确断言 B，其他场景仍精确断言 A、B。新增 UNKNOWN_COMMITTED、FAILURE_COMMITTED、CANCEL_COMMITTED 分别检查接管后新派工、未知耗尽和撤销的提交状态。测试在独立事务把指定任务的租约时间移到数据库当前时间以加速接管，不改变生产期限。
- 下单在先的原断言移入 RevocationRaceTest。DISCARD_COMMITTED 额外覆盖收到撤销冲突后立刻退出的诊断提交点。普通同参接管另用数据库自然到期计时，与强制过期的崩溃夹具分开。

## 运行与升级

- 事务内先用单调时钟设置本轮本机等待上限，随后用数据库时钟写截止时间和租约。提交耗时计入本地等待预算，数据库时钟单独决定租约是否有效。接管时按签名尝试决定是否为重试，RETRY_A 的新尝试使用正常目录。同步日历和补充确认保留逐次调用截止和有序记录。
- 授权已经过期或派工与已签事实不符时拒绝继续，不补签、不自动续权。无后台扫描器。未收到后续请求时，悬空任务会保持 AUTHORIZED，持有者仍可撤销。
- 本机独立测试 schema 从改动前 JAR 的 V11 升至 V12。旧规则 RETRY_A 订单重放与原图相同，公钥验证可信，旧待确认与旧付款都返回 409 RULES_CHANGED，新 ROOT 记录 procurement-rules-2。详见[测试记录](../testing/TEST_STRATEGY.md#dist-42)。
