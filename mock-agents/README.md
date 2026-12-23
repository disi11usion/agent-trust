# 独立编排、模拟商户和模拟日历

在仓库根目录执行 `python3 -B scripts/local-stack.py start`。用 `status` 检查，`stop` 停止。端口和身份见 [local_stack.py](../scripts/local_stack.py)。需要本地 PostgreSQL 19、Java 25、Rustup、OpenSSL、Python 3.11+、Bun 和 Node.js。仅使用模拟数据。

编排方在 /v1/runs 只接收带 intakeVersion 和 parameters 的采购 58 或排期 59 凭证。角色通过 /v1/calls 接收带 mandateId 的登记凭证。商户只在 /v1/catalog 接收查价，保留旧签名报价日志的读取。旧的 /v1/dispatch 与 /v1/attempts 已从角色进程移除。每个角色必须配置 EVIDENCE_PORT。CalendarAgent 按参会人接收 LOOKUP，SchedulerAgent 处理 SCHEDULE，BookingAgent 提出 BOOK_MEETING。商户程序的独立日历实例使用 EXECUTOR_ROLE=Calendar、专用密钥和文件，拒绝报价与采购操作。默认开发数据在 .local/stack。不要在不同身份间共用台账、清单令牌或密钥。

[测试命令](../docs/testing/TEST_STRATEGY.md#evid-59) · [版本和权限](../docs/adr/0042-external-scheduling.md)

## 模拟商户执行

增加有独立密钥和公钥固定目录的 PaymentAgent。编排方设置 PAYMENT_AGENT_PORT、MERCHANT_PORT，商户同时设置 EVIDENCE_PORT 和绝对路径 MERCHANT_LEDGER。该文件单进程独占，必须与 MERCHANT_JOURNAL 及其压缩临时文件分开。只使用本地模拟数据。启动会验证旧记录并向平台重发签名回执，不能随意删除、替换文件或换掉验签公钥。

商户 POST /v1/execute 收到登记凭证后自行查结论，落盘后上报。PENDING 表示已执行、待补报，不得据此重复付款。START 或 APPROVE 运行可完成订单并提出付款申请，用户另行确认的 PAYMENT 凭证仍通过 POST /v1/runs 提交。见[复现命令](../docs/testing/TEST_STRATEGY.md#evid-58)。强退测试专用的 fault-injection 构建输出到 target/faults，正常构建不启用。
