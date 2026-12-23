# ADR 0042 · 两个领域统一使用外部编排

2026-12-23，EVID-59，基线 dc7bff0。范围见[第四步](../EVIDENCE_PLATFORM.md#第四步-evid-59迁移会议排期删除旧流程)。工作台与部署不在本步。

## 核对与决定

- 采购已经使用版本 58 的登记、结论和回执，V17、V18 的表没有领域限制。采购沿用 58。排期使用 intakeVersion=59、scheduling-rules-3、同一组消息与时间约束。新任务统一 external。历史 internal 和版本 57 只读，写入返回 RULES_CHANGED。保留旧信封、快照、台账和图的独立复验，不重写旧迁移。
- 排期仅签发 START，intentType=BOOK_MEETING。required 是逗号连接的参会人，parameters 为 attendees、durationMinutes、windowStart、windowEnd。授权仍按原解析规则限制 2 至 4 人、30 或 60 分钟。五个原场景不变。
- Rust 编排方并行登记 CalendarAgent-姓名 的 LOOKUP，无上游，一行 attendee。沿用旧角色映射，进程和公钥名为 CalendarAgent。日历只返回该人的 attendee、busy 或 INVALID_TOOL_RESULT。SchedulerAgent 的 SCHEDULE 引用参与计算的 LOOKUP 返回事件。参数首行为授权的四个字段，其后每行 id、busy。结果为 attendees、durationMinutes、start、end 或 NO_COMMON_SLOT。BookingAgent 的 BOOK_MEETING 引用排期返回，原样提议这四个字段。结果的 used 与引用一致。每个角色直接向平台上报，签收后交回编排方。排期失败不生成预订。
- 编排方登记 Calendar 的 EXEC_BOOK，引用一条 BOOK_MEETING 申请。专用日历进程使用独立密钥和文件，复用商户结论和持久化代码。只在范围内且结论可信时执行。按任务、授权版本唯一，执行编号为 bookingId。平台用完整输入独立重算最早时隙、缺失和遗漏，不能靠编排方声明通过核验。
- 原 TaskWorkflow、服务类、派工和恢复与历史读取耦合。把新建和凭证签发保留在平台，将过往流程的写入实现从运行产物移出。历史对照用 git 中固定版本的程序，不保留可由生产配置启用的后门。架构测试约束主源码和运行依赖。实际删除量、脚本和测试记录在验证后补充。

## 实现取舍

- 两个执行方使用同一个 Rust 可执行文件，启动时固定身份。日历禁用报价接口，使用独立的调用凭证、信任公钥、清单令牌和预订文件。签名清单沿用 merchant-calls 域，核验时以任务领域选定预期签发人。Calendar 只能对应 EXEC_BOOK。一个进程不能载入另一个角色的执行记录。
- CalendarAgent 的日程输入只有角色声明，缺少独立工具回执。新 INGEST 采用 AGENT_GENERATED，保留旧任务的 TRUSTED_TOOL 复验语义。SchedulerAgent 声明的选时必须满足窗口、时长、共同空闲和最早时段，平台从授权、所有已采集日程和实际引用重算。执行日历保存预订，模拟忙时来自固定夹具，各模拟任务相互独立。
- 新任务不再有内部流程配置分支。平台代码移除旧的角色调用、同步工具、确认恢复、执行器以及订单、付款、预订的插入语句。原始签名、调用启动记录、旧规则、旧台账与历史重建保留。V1 至 V18 和冻结样本未变。原始版本 57、internal 未完成任务的用户写入入口均拒绝继续执行。
- 原有工作台和容器尚未随运行拓扑切换。开发时使用本地启动器和开发代理。历史浏览器旅程在 CI 使用固定版本的后端，新流程在真实进程测试中验证。当前没有面向版本 59 的浏览器验收。
- 以 dc7bff0 为基准，Java 主源码从 151 个文件、14,220 行降到 122 个文件、10,803 行，净减 3,417 行。Rust 各包 src 目录排除 tests.rs、tests 子目录后，从 4,037 行变为 4,008 行。按换行符统计，包含注释和空行。

## 测试迁移

1. ExternalFlowTest 原先要求新会议走 internal 并同步 ALLOW，现在核对 external ROOT、签名凭证、重复确认及登记前只有两条事件。真实运行后由 scheduling-test.py 核对 ALLOW、时间、原始回执、对账与唯一性。
2. ExternalHistoryTest 新会议要求 external=true 且状态仍为 PENDING_CONFIRMATION。旧会议无该标记的断言移到 history-test.py 的同库升级场景。EvidenceListenerTest 改为默认启动，纯验签 JVM 默认关闭，保留显式配置测试。
3. 删除的内部写入 API 曾供 55 个测试源文件使用。这批文件原样迁到 backend/src/legacy-test，含 43 个测试类。scripts/legacy_runtime.py 从固定提交 dc7bff0 提取生产代码并运行这些历史断言。默认 Maven 测试只测当前平台，仍直接运行 FrozenEvidenceTest。旧跨进程脚本用固定版本制造内部任务，纯验签重启使用当前程序。脚本不会给新应用提供切回内部流程的开关。
4. Rust 移除 /v1/dispatch 和 /v1/attempts。旧缓存测试保留原样重放、异参冲突、容量和过期检查，原查询路径明确返回 404。旧付款提议测试改在登记凭证下验证六个业务字段及 orderId。时段测试从仅比较 start 改为比较完整四字段。签名类型和参数摘要检查保留。
5. 测试执行范围见[本轮记录](../testing/TEST_STRATEGY.md#evid-59)。历史测试、CI 配置和本次实测分开统计。

## 退役后的写入边界

只持公钥的进程在确认、批准、撤销和付款确认入口先检查签名身份，再查目标或开启事务。合法格式的这些写请求统一返回 403，避免在只读连接上尝试加锁。具备签名身份的进程仍按任务归属与历史版本判断，旧任务继续返回 409。四进程回归逐次比较任务列表、两份事件图和两份付款报告。

## 归档测试与当前执行代码

- 旧确认记录和结果的读取助手 ConfirmationRepository、RecordedOutcome 只供 FrozenEvidenceTest 导入，发布包不携带这两个类。保留十组原始样本、历史签名、授权快照和台账核对。删除内部网关专用的 executionSnapshot、requireCurrent 及执行标记。冻结的 PENDING 样本检查 ROOT 没有执行能力，旧任务的 409 通过 policy-test、history-test 和 IntakeTest 的实际命令入口验证。
- 旧登记协议的 Mandate、Intent、CallTicket 和四字段结束声明仍被跨语言向量使用，移入协议测试。运行时要求版本、参数和登记凭证中的 mandateId，当前商户不再提供 /v1/quotes。search-test 用 dc7bff0 写入报价日志，随后用当前商户验签并逐字节检查原文件未改。
- external-test 的场景转入 settlement-scenarios。版本 57 的 EXTERNAL_PAYEE 只在下单时接触文本。版本 58 的合法订单无该信号，付款报告须在 payee 上指出 VIOLATION。PaymentAgent 停机时同样保留已提交的订单。现有订单不能被解释为付款成功。
- 当前程序不接收流程切换参数。只有归档平台启动时使用 agenttrust.flow。旧版浏览器实验和升级前的生产者使用同一固定版本的 Java 和 Rust。

## PR 21 的并发复验与异步回执

两次 CI 的 96 路查价在结果或 ACK 阶段超过 2 秒。继续执行原来的三轮并发，不延长凭证期限。增量重建可以复用同一验签器内、同一信任来源、同一消息类型和完整信封的成功验签。每次仍从库中读取原文，解析并检查角色、绑定、时间、边、冲突和锚点。新请求入站及 FULL、verifyFull 均独立验签。禁止缓存业务结论。

编排方结束时可能尚未收到付款收据。只允许 PAYMENT 的 RECEIPT_PENDING 等待原回执补报，必须复验签名、付款归属、唯一台账和对账，不重发付款。订单申请仍需完成才能进入付款阶段。平台故障测试只在已确认主动停机后对原回执的相同字节重发模拟暂时不可达，恢复后继续比较原收据与付款次数。
