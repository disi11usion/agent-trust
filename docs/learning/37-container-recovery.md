# 37 · 从运行凭证追到容器恢复

先读 [ADR 0043](../adr/0043-container-evidence.md)，再按[演练手册](../deployment/DEMO.md)准备本机环境。以下命令只针对本机演练。

1. 用 `python3 -B deploy/rehearse.py https` 看一次确认如何拆成两次请求。浏览器向平台确认，随后把凭证原字节发给 /run/v1/runs。202 只能说明已受理。真实订单、付款和会议预订要对照任务图、执行回执和签名清单。
2. 用 `python3 -B deploy/rehearse.py faults` 看断线后的证据。停止平台时，编排方可能受理凭证，但拿不到调用登记。停止编排方不会让平台自行执行。商户不可用或某一报价链路断开时，查询失败会保留，不能得到付款权限。
3. 用 `python3 -B deploy/rehearse.py rollback` 观察应用版本切换。数据库、台账、身份和已用凭证目录留在发布包外，旧版本恢复后必须能复验同一份证据。迁移集合变化时不能自动倒退。
4. 用 `python3 -B deploy/rehearse.py backup` 查看五份加密归档的恢复检查。演练先停止写入方，再导出测试库并归档文件。验收时核对数据库中的回执、台账原文、密钥目录和凭证标记。演练临时私钥不用于长期备份。

平台的 24 小时清理只针对演示数据。若旧任务已经不再可查，执行台账仍可有对应的历史记录。不能因为平台当前看不到回执就重新执行。

## 区分当前程序与历史回放

先看 scripts/legacy_runtime.py 如何选择签发端。运行 `python3 -B scripts/restart-test.py`，前三个进程生成和重读历史，第四个进程只带公钥运行当前 JAR。四条写请求逐条核对 403 与重读结果。再看 VerificationOnlyTest 如何先借一次真实连接校准计数，然后验证四个服务调用没有增加借用次数。仅检查表中行数无法发现先加锁后回滚的错误。

运行 `python3 -B scripts/external-faults.py`，对比 OrderAgent 与 PaymentAgent 停机。前者没有下单申请，后者已有订单和执行回执，但没有付款申请。最后用 `python3 -B scripts/external-switch-test.py` 检查版本 57 图和报告能否原样重建。浏览器回放使用历史程序，不能替代当前平台的进程测试。

## 为什么平台看到付款时，编排仍可能显示失败

用 `python3 -B scripts/settlement-faults.py late` 运行 pending_run。商户先持久化付款，再上报签名回执。测试代理让本次上报暂时不可用，直到编排方结束。此时商户已有一笔付款，平台没有收到回执，图上仍是 AWAITING_RECEIPT。

放行补报后，原来的 RUN_END 仍然是 FAILED / RECEIPT_PENDING。查同一凭证、同一付款申请的执行记录，应看到 EXECUTED。检查原始回执、唯一付款、可信图和对账结果，再对比未变的结束声明。这也是并发采购测试只等待这类付款回执的原因。
