# 从可信采集到独立重建

## EVID-60 单机容器

[ADR 0043](../adr/0043-container-evidence.md) 在同一台主机隔离平台、编排、十个角色、商户、日历和数据库。演练另有一个 edge。生产模板通过宿主 Caddy 将 /api/ 和 /run/v1/runs 交给不同的 Unix 套接字。19100 只供原始证据，所有业务流量都不需要数据库网络。容器与本地进程使用相同签名协议。

## EVID-59 当前运行边界

Submission 为两个领域创建 external ROOT。ExternalMandates 负责确认、补充确认与撤销。平台用任务行的 domain_id 选择领域，签名绑定领域。采购沿用版本 58，排期使用版本 59。平台的应用出站 HTTP 客户端只读商户或日历的签名清单，先释放数据库快照。角色先上报再交付，编排进程负责并行及后续调用。日历进程独占预订文件，执行后先同步再上报。

编排进程只启动带版本的运行。当前登记凭证及结束声明都必须绑定 mandateId。平台在可信和受损历史中共用同一套运行与结束事件查找，受损历史只展示临时状态和证据缺口。

主程序不包含内部派工、回放执行、租约或业务台账写入。旧证据由冻结样本、跨版本同库读取和历史公钥核验覆盖。详见 [ADR 0042](../adr/0042-external-scheduling.md)。下文为各版本实施时的结构。

## EVID-58 的两次运行

新 external 采购在 ROOT 中签入 intakeVersion=58。用户的开始或补充确认凭证交给独立编排进程。OrderAgent 提出申请并先上报，编排方登记 EXEC_ORDER，再把原凭证和申请参数交给模拟商户。商户独立查询平台。执行后先把原始凭证、查询、结论及签名回执写入独立文件并同步，再上报回执。编排方拿齐回执和平台收据后才能引用订单结果，请 PaymentAgent 提出 PAY 申请。缺少收据时只能等待补报，平台不会替它续跑。

用户通过已有 execute 入口确认付款。新 PAYMENT 凭证只对应当前版本的一条申请，必须另交给编排进程，后者登记 EXEC_PAY。商户复用同一执行协议，并核对本地订单。商户的签名清单是平台在此流程中唯一的出站读取。签发和接收在独立证据端口，网络读写在数据库事务外。对账先读本地快照，再查清单。商户在等待结论或上报时都允许读取台账。

版本 57 的既有采购只读复验。默认 internal 和会议仍使用原网关。[ADR 0041](../adr/0041-merchant-execution.md) 记录选择理由，下面的第二步说明保留作历史参照。

## EVID-57 的采购流程

[ADR 0040](../adr/0040-external-procurement.md) 增加了正式用户凭证。平台在新建采购的 ROOT 中签入流程。默认 internal，会议始终留在原流程。切换默认值不修改已有 ROOT。运行中的外部任务要保留回环证据端口，切回 internal 后可显式设置 agenttrust.evidence.enabled=true。

|组件|所做的事|等待外部响应时|
|---|---|---|
|工作台|确认后将原始凭证提交到开发代理 /run/v1/runs，轮询当前图，展示缺口与评估|不重发确认或启动请求|
|编排进程|验证凭证，按编号防重，在后台规划、并行询价、选择是否重试或重新规划、登记下单申请|不接库，收不到结果不发 ACK|
|采购角色|核对登记凭证和参数，签名上报，验收据后交付|不持有平台私钥|
|商户|验证签名、期限、角色、范围和参数，记录并签发报价或失败回执|没有登记凭证不查价|
|平台|确认授权、签发凭证、接收声明、重建完整历史和读取商户清单|接收完正文才进入事务，提交后写响应，对账先释放快照连接再读清单|

本阶段只评估下单申请，不写订单、不付款。工作台开发代理和本地 Rust 进程的启动参数见 [Rust 说明](../../mock-agents/README.md)。线上 Caddy 和容器路由保持原样。

## EVID-56 的独立接收入口

默认 internal 沿用下文的流程。设置 agenttrust.flow=external 时，仅在 127.0.0.1 的 agenttrust.evidence.port（默认 19100）启动独立的 EvidenceListener。公开 MVC 与 Unix 套接字没有这些路由，内部端口不挂载工作台、管理或 /api。两个 Caddy 入口显式拒绝证据路径。每次最多 32768 字节，同时最多 64 个处理请求，单任务上限 256 个事件。另设 128 个等待名额，最多等待 1.5 秒。执行器开始读取后，头部、排队和正文共用 3 秒总期限。超时中断当前读取，完整读入后取消定时器才调用接收服务。第一步仅用测试夹具准备外部授权，第二步已接通确认入口。任何失败均不自动退回 internal。

在 /v1/evidence 下，POST /calls 返回 call-ticket，/results 返回带事件编号的 result-receipt，/acks 和 /runs/end 记录签名声明。详见[方案第 3 节](../EVIDENCE_PLATFORM.md)与[实现差异](../adr/0039-evidence-intake.md)。IntakeService 先验原始载荷，再锁任务、复验已存历史、检查授权，使用 IntakeWriter 追加事件。V15 的 evidence_messages 原样保存收发字节，主键按任务、尝试和类型去重。独立的 evidence_rejections 记录拒收原文与原因。等待收发时没有数据库事务或连接。

新报告读取完整任务以配对后到的确认，按调用方提供的 DATA 和被调用方实际使用的 DATA、DECISION 分别追踪。平台不因收到登记或结束声明产生任何订单。下文的派工、恢复和网关执行只描述 internal。

## 远程采购确认的提交顺序

```mermaid
flowchart TD
    S[锁任务，授权、签名并写派工] -->|提交 AUTHORIZED| B[事务外派发或查回结果]
    B --> R[重新锁任务，核验历史、授权和派工]
    R -->|已撤销| D[只存迟到摘要，返回 REVOKED]
    R -->|租约和尝试匹配| W[EvidenceRecorder 按派发顺序写结果]
    W -->|同一事务提交下一轮派工| B
    W -->|下单申请| G[CriticalGateway 独立重建与裁决]
    G -->|允许| F[提交裁决、订单、结果与付款派工]
    F --> B
    W -->|付款提议| P[提交付款申请，等待用户触发]
    W -->|查询结束或提议失败| Q[提交本轮状态]
    G -->|拒绝或待确认| Q
```

## 从同一数据库快照重建

```mermaid
flowchart TD
    Q[只读查询] --> T[TraceService 读取 PostgreSQL 快照]
    G[CriticalGateway] --> T
    T --> V[EvidenceGraph 与 EvidenceVerifier]
    V --> P[目标前缀与反向 BFS]
    P --> H[核对必要证据和血缘，生成 TraceReport]
    H --> A[授权复核与 Assessment]
    A -->|执行前裁决依据| G
    V --> X[ExecutionCheck 核对完整历史与台账]
    H --> UI[工作台]
    A --> UI
    X --> UI
```

读写入口共享重建核心。Review 组合历史报告、历史判断和明确隔离的后续结果。CriticalGateway.enter 持有任务锁，按同一申请重新验证。ALLOW 才能生成不可变 Command，订单、付款、决策和证明在同一事务提交。重放只返回已配对回执。状态不合法返回冲突。

- [采集时序](EVENT_MODEL.md) · [线程边界](TRACE_CONTEXT.md) · [平台签名](CRYPTOGRAPHIC_EVIDENCE.md)
- [类型边](EVIDENCE_GRAPH.md) · [重建流程](TRACE_RECONSTRUCTION.md) · [血缘](PARAMETER_LINEAGE.md) · [历史接口](TRACE_REPORT.md)
- [意图与网关](INTENT_VERIFICATION.md) · [信任模型](TRUST_MODEL.md) · [测试](../testing/TEST_STRATEGY.md)

## DIST-42 · 采购首次确认

[PurchaseConfirmation](../../backend/src/main/java/com/agenttrust/procurement/PurchaseConfirmation.java) 用 REQUIRED 划分事务。[SearchRound](../../backend/src/main/java/com/agenttrust/procurement/SearchRound.java) 通过签名计划和场景区分库存探测、新计划和重试。授权和首轮派工一起提交，下一轮派工与本轮结果一起提交。最后一轮在原事务调用 MANDATORY 网关。每次继续都重新核对独立日志、完整历史、派工、租约和授权。DIST-43 将补充确认接入同一执行循环，DIST-45 将排期也拆为短事务。

[撤销和接管规则](../adr/0028-short-transactions.md) · [运行表](../database/DATABASE_DESIGN.md#v12) · [实测](../testing/TEST_STRATEGY.md#dist-42)

## DIST-43 · 搜索角色的进程边界

SearchTransport 在授权事务中准备一次性批次。local 保留内存目录，remote 由平台签发派工单并按角色投递到三个独立的回环 HTTP 服务。等待响应和接管时查询原尝试都在事务外。平台重获任务锁后，AgentProofs 将信封与已签受理逐项核对。EvidenceVerifier 每次重读原始信封，公钥读者不访问智能体。DIST-43 的历史远程报价保留 AGENT_GENERATED。

confirm 和 recover 只处理版本一。ApprovalPreparation 复核原申请及摘要，将版本二授权与首轮派工一并提交。初次审批和每轮继续执行都要验证版本一的认领、场景和完成签名。租约到期后只能携带原申请和摘要重发 approve 接管审批。网关与本地台账仍在平台，最终提交边界不变。[协议决策](../adr/0029-remote-search.md) · [本地运行](../../mock-agents/README.md)

## DIST-44 · 商户和对账

搜索进程转交平台签名的派工单。merchant 校验受理范围，读取模拟目录，签发回执并同步追加本地文件。搜索进程签署包含回执的结果。平台核对两个签名、派工及原始内容后，才能按 TRUSTED_TOOL 记录报价。平台是唯一数据库访问者，商户不调用平台网关。

MerchantReconciliation 从已验签的平台快照读取尝试，释放连接后向回环商户请求独立签名清单。诊断只比较两侧数据。只读 TraceReport 始终使用已存信封与公钥，不访问商户。[协议与限制](../adr/0030-merchant-reconciliation.md)

## DIST-45 · 其余角色

平台独立记录各次受理和派工，事务外等待后按任务重读。比价只在已签候选编号中选取；下单、付款和预订角色只提议，平台写 EXEC_REQ，CriticalGateway 重新构造报告并裁决。远程订单事务内提交付款提议的受理和派工，确认请求在下一轮返回付款申请。用户的 execute 请求另行裁决。未取得付款提议时保留已批准的订单，不产生付款。

MeetingConfirmation 先提交日历派工。CalendarAgent 独立处理每位参会人的日历，平台按派发顺序存证。SchedulerAgent 选时段，BookingAgent 返回预订申请。平台独立重算必要输入、共同空闲和最早时段。见 [ADR 0031](../adr/0031-remote-roles.md)。

## DIST-46 · 单机容器网络

本地用 [Podman 原生 YAML](../../deploy/podman/) 管理 14 个独立 Pod。每个 Pod 的基础容器承载网络，应用容器负责业务。故障注入、端口与内存检查分别定位两者。17 个网络中只有 edge 可以对外连接。详见 [ADR 0035](../adr/0035-podman-rehearsal.md)。

```mermaid
flowchart LR
    B[浏览器] -->|HTTPS| E[Caddy]
    E -->|api 私网| P[平台]
    P -->|data| DB[(PostgreSQL)]
    P -->|各自派工网络| S[三个搜索进程]
    P -->|各自派工网络| A[另外七个角色进程]
    S -->|三条独立报价网络| M[模拟商户]
    P -->|audit 只读对账| M
    M --> J[(商户日志)]
```

图中合并显示同类进程。每个角色独占一条与平台相连的内部网络，角色间没有共享网络。平台 HTTP 仅绑定代理侧 api-inlet，商户和智能体不发布宿主端口。数据库网络仅包含 PostgreSQL 和平台。仅边缘代理有外部网络。全部应用容器非 root、根文件系统只读，数据、证书、日志和临时文件按需单独挂载。[设计和运行限制](../adr/0032-single-host-compose.md)

## 包结构

后端按功能分包，同属一个模块化单体。核心（evidence、trace、gateway、runtime）不认识任何具体业务，业务规则通过 [ActionDomain](ACTION_DOMAIN.md) 接口接入，每个任务记录自己的领域。现有采购和会议排期两个实现。

| 包 | 职责 | 主要类 |
|---|---|---|
| evidence | 证据格式、规范编码、签名、持久化、建图与验签。远程证明交给 AgentProofs 核验 | Evidence, EvidenceProfile, Canonical, PlatformKeys, EvidenceRecorder, EvidenceChain, CallJournal, DispatchRepository, EvidenceRepository, EvidenceGraph, GraphValidation, EvidenceVerifier, AgentTraceContext |
| trace | 按目标申请重建前缀、通用血缘路径与报告，只读 | TraceService, HistoricalAssessment, CallHistory, TraceReconstructor, ParameterLineage, TraceReport |
| gateway | 历史判断、执行网关、裁决落库、领域执行器接口与通用执行核对 | CriticalGateway, Executor, Assessment, ExecutionCheck, Verdict, Decision, DecisionRepository |
| workflow | 各领域共用的提交、首次确认、执行与撤销；领域工作流接口 | TaskWorkflow, ConfirmationRecovery, DomainService |
| domain | 领域插件接口与按任务选择 | ActionDomain, DomainRegistry |
| runtime | 一次性工具批次、并行派发、截止时间和异常分类 | TracedInvocations |
| authorization | 领域中立的意图、授权版本（limits 为 jsonb）与首次确认摘要 | Intent, Grant, Proposal, AuthorizationRepository |
| task | 任务行与状态 | Task, TaskStatus, TaskRepository |
| procurement | 采购领域实现：意图解析、智能体、证据规则、血缘规则、请求策略、执行器、订单与付款台账 | ProcurementDomain, PurchaseIntent, ProcurementAgents, ProcurementEvidenceChecks, QuoteComparison, ProcurementLineage, ProcurementExecutor, ProcurementLedger, ProcurementService, PurchaseConfirmation, SearchRound, LedgerRepository |
| remote | 派工与结果信封、公钥目录、私网 HTTP 适配、存证复验与只读对账 | Ticket, Envelope, AgentKeys, AgentTransport, ExchangeRepository, AgentProofs, RoleCalls, RoleWire, MerchantReconciliation |
| procurement.demo | 本地确定性模拟与故障场景 | Scenario, MockCatalog |
| scheduling | 第二个示例领域：会议排期 | SchedulingDomain, SchedulingAgents, SchedulingEvidence, SchedulingInputs, SchedulingLineage, SchedulingExecutor, SchedulingLedger, SchedulingService, MeetingRound, BookingRepository |
| web | HTTP 协议转换与本地持有者 Cookie | TaskController, TraceController, OwnerCookie |
| shared | 异常映射、冲突守卫与可选遥测 | ApiExceptionHandler, Preconditions, Telemetry |

执行路径与授权表已在 [ADR 0008](../adr/0008-domain-neutral-gateway.md) 中领域中立化。仍偏向采购的地方：Outcome 的字段名和历史列表的“已付款”标记沿用采购含义。

前端 app 中的 useWorkbench 负责查询和命令，useTraceSelection 负责报告匹配和定位。lib/graph.ts 投影事件并布局，features/setup 管理表单，features/trace 展示调用图、时间线及证据核对。见[模块边界](../adr/0012-module-boundaries.md)。

## RECOVERY-21 确认恢复

[ConfirmationRecovery](../../backend/src/main/java/com/agenttrust/workflow/ConfirmationRecovery.java) 在首次授权之前锁定任务并核对已签输入。HTTP 持有者可重发原确认，或向 `POST /api/tasks/{id}/recover` 发送同一份 `{"version":1,"inputs":"STANDARD"}`。后者要求已存在确认记录，锁竞争立即返回 409 IN_FLIGHT。采购首次确认遇有效租约时，普通同参请求在事务外短暂休眠并重新检查。排期也在轮询间隔释放连接。只读 calls 的 INCOMPLETE 语义保持不变。成功重放返回原 eventId、后续请求或预订回执及 replay=true。授权过期不能借恢复继续执行。见 [ADR 0013](../adr/0013-confirmation-recovery.md)。

## PERF-22 重建成本

[实测矩阵](../testing/TEST_STRATEGY.md#perf-22)区分目标前缀和完整历史。锁内全历史验签会放大同任务排队时间。暂保留完整验证，见 [ADR 0014](../adr/0014-reconstruction-cost.md)。

## 独立核验和分析

[TRUST-23](TRUST_MODEL.md#trust-23--可选历史下界) 由 HistoryWitness 在启动时核对独立清单，EvidenceVerifier 在重建时检查历史下界。可选[分析模块](AI_INTEGRATION.md)只依赖完成后的只读报告，单独保存建议。核心模块和网关不依赖分析模块。

## Phase 6

[增量验签](TRACE_RECONSTRUCTION.md#verify-25-增量验签)仅在 EvidenceVerifier 内复用成功的签名校验，TraceReport 和网关仍读取本次数据库快照。[锚点维护](ANCHOR_PUBLISHER.md)使用同一 JAR 的非 Web 启动方式。AnchorPublisher 取得文件锁后调用 HistoryWitness.inspect，事务内全量验签，事务结束后 AnchorJournal 发布。服务进程不写锚点。

## Phase 8 · 查询与执行分工

采购搜索与本地日历共用 TracedInvocations。SearchRound 和 MeetingRound 负责认领受理记录、安排重试。SearchTransport 和 MeetingRound 在提交后消费批次。远程日历经 RoleCalls 发送签名派工。EvidenceRecorder 保存受理与返回。受理前拒绝从 CallJournal 独立落库。CallHistory 只读复核两种记录，ConfirmationRecovery 仍只消费受理历史。TraceReconstructor 只在可信申请前缀上计算风险，Assessment 只读既有规则。网关仍以任务锁、授权与不可变命令控制模拟副作用。[报告与审计接口](TRACE_REPORT.md)
