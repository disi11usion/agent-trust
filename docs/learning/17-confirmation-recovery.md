# 17 · 请求没收到响应，可以重试吗？

读 ConfirmationRecovery.run，再看 TaskWorkflow.confirm 里的 beforeGrant。依次找出哪个事务提交了受理指纹，哪个事务提交了订单。最后到 CriticalGateway 看付款申请与付款台账的区别。

用 CrashRecoveryTest 对照 ORDER_BEFORE_COMMIT 和 ORDER_AFTER_COMMIT。两个写进程都没把确认响应交给调用者。前者重启后只有 ROOT、受理指纹和六次无终结记录的调用，后者已有订单与待付款申请。再次请求时，只有前者会重跑模拟。两个案例的第二次重试都应返回 replay=true、同一申请，付款仍为零。

把场景从 STANDARD 改成 WRONG_CHOICE，逻辑调用键仍可能相同，但恢复指纹发生变化。运行 ConfirmationRecoveryTest 查看冲突、损坏证明、日历失败及预订重放。ConcurrentConfirmationTest 对照八个连接的全部返回和数据库行数。思考断网后如何确认外部付款是否到账。数据库行锁只能保护本地事务。
