# 从签名轨迹到任务诊断（历史实验）

> 以下方法、类名、命令和指标记录 5fa9218 当时的实验，已由 [ADR 0006](../adr/0006-trace-first.md) 取代。当前实现见[学习路线](../learning/README.md)。

## 读写路径

```mermaid
flowchart LR
    UI[中文工作台] --> C[TraceController]
    C --> S[ProcurementService]
    S --> R[ProcurementRuntime]
    R --> W[EvidenceRecorder]
    W --> K[PlatformKeys]
    W --> DB[(PostgreSQL)]
    S --> G[CriticalGateway]
    G --> T[TraceService]
    C -->|历史请求| T
    DB --> V[EvidenceGraph 与 EvidenceVerifier]
    V --> B[TraceReconstructor 与 ParameterLineage]
    B --> T
    T --> A[Assessment]
    A --> G
    G -->|不可变命令| DB
    C -->|任务只读| D[DiagnosticService]
    D --> V
    D --> T
    D --> P[PrefixAnalysis]
    P --> E[SideEffectAudit]
    DB --> E
    E --> H[Attribution]
    H --> N[可选 TrajectoryBaseline]
    N --> UI
    S -.可选耗时.-> O[OpenTelemetry]
    D -.可选耗时.-> O
```

```mermaid
sequenceDiagram
    actor U as 用户
    participant S as ProcurementService
    participant R as ProcurementRuntime
    participant G as CriticalGateway
    participant T as TraceService
    participant DB as PostgreSQL
    U->>S: 提交采购模板
    S->>DB: 创建任务、意图与已签 ROOT
    U->>S: 确认授权和本地模拟输入
    S->>DB: 锁任务，创建授权与已签 AUTHORIZE
    S->>R: 计划与委托
    par 本地目录
        R->>R: 查询 A
    and 本地目录
        R->>R: 查询 B，可另有 C
    end
    R->>DB: 串行写入采集结果、比价输入与选择
    alt 仅查询且正常结束
        S->>DB: 保存完成状态，无执行申请
    else 提出订单
        R->>DB: 写订单申请
        S->>G: 校验订单
        G->>T: 读历史前缀，验签和业务重算
        T-->>G: Assessment
        alt 拒绝或等待确认
            G->>DB: 保存裁决，不创建订单
            opt 人工确认
                U->>S: v2、申请标识、候选摘要
                S->>DB: 复核 v1，撤销旧版，签发 v2
                S->>R: 重新采价，再走同一订单网关
            end
        else 允许
            G->>DB: 裁决、订单、执行结果与付款申请同事务提交
            U->>S: 申请模拟付款
            S->>DB: 锁定所属任务
            S->>G: 按付款事件执行
            G->>T: 独立重建，验证参数与意图
            G->>DB: 检查尾部、回执、最新授权和订单锁价
            alt 已提交的同命令
                G-->>U: 原回执
            else 校验通过
                G->>DB: 提交裁决、唯一付款、回执和完成状态
            else 违规
                G->>DB: 提交拒绝，损坏证据不续签
            end
        end
    end
```

## 快照与数据流

历史查询按 EXEC_REQ 截断。实际裁决需另查后续 VERDICT。当前权限由最新版本和数据库时钟决定。任务级入口在独立的 REPEATABLE READ 只读事务中读取完整任务，包含后续写入及各版事实。用户切换旧请求只改变历史面板。审批也调用 TraceService.review，因此将诊断挂到 review 会把非必要依赖带入审批事务。新入口独立授权、独立失败。

1. DiagnosticService.measure 先查归属，批量加载节点、类型边与裁决。全图一次验签，任何结构、摘要、历史或签名失败都停止，返回缺口，省略业务结论。无法解码的证据返回 422。
2. 只对关键请求和纯查询的比价 RETURN 使用 businessSnapshot。沿用已验证全图的可信性，按边重取该请求前缀内的祖先、完整性和血缘。复用 TraceService.assess 的原文、授权、版本、审批和 Assessment 校验。一次替换协议至多三个判断点。超出返回 PROTOCOL_LIMIT。正常查询不创建伪造的 EXEC_REQ。
3. PrefixAnalysis.analyze 沿 eventNo 单遍回放。用户、授权、委托、接收、工具原始输入、裁决、结果和撤销是上下文。规划 DECISION、失败或返回的 SEARCH、REPLAN、比价 DECISION、EXEC_REQ 各计一步。RETRY 与下次尝试合并。未完成的 ACCEPT 不臆定为调用。步骤用终结事实定位，重试与数据证据另列 ID。固定目录只有 A、B、C，无法据此证明外部工具在线。
4. 结构判断字段、金额与标识格式。执行判断当前计划、可信报价、所选输入、订单来源、此前是否已付。授权判断已签范围、失效、角色与规则命中。签名合法但遗漏 B 可技术可执行，业务输入不全，订单被阻止。firstErrorDepth 取首个结构或执行无效步骤，全部有效取 T+1，遇到更早的未知则为空。另列 firstUnauthorized、历史 firstDeviation 与有证明的网关事件。
5. RETRY_OF 需指向同一委托上不同 attempt 的超时。新 REPLAN_OF 仍指旧计划，另以 DATA 引用同计划的 NO_STOCK 失败。触发不能重复消费。后续比较必须使用新计划完整输入。旧记录缺少关联时不把临近失败当触发。原签名保留。
6. SideEffectAudit 对比命令哈希、裁决行及其动作、VERDICT、EXEC_RESULT、订单版本与字段、支付决策键、幂等键及回执。READ、WRITE、FINANCIAL 只覆盖本地业务。没有外部写入，平台审计不算用户副作用。PROPOSED、WAITING_APPROVAL、BLOCKED、COMMITTED、UNKNOWN 分开。台账计数按行，未配对行保留并降级。重放和回滚未单独签事件，因此不推断重放次数或声称已观测回滚。付款成功需有相匹配的先前订单。查询目标可独立成功。
7. 归因使用可信规则命中、缺口、直接依赖和可核验裁决。仅对有候选的假设给出支持、反驳或证据不足，未列出的假设没有逐个穷举。缺报价可证实事实但没有可定位的过错主体。外部文本的来源记录和首次改写请求分别用 origin 与 manifestation 表达。路径为有证据支持的一条最短路径，不证明唯一因果或恶意。

```mermaid
flowchart LR
    B[B 报价 459] -->|DECISION| D[比价选择 A 486]
    A[A 报价 486] -->|DATA| D
    D --> R[比价返回] --> Q[订单申请] --> V[网关拒绝]
    D --> H[重算最低价]
    H --> F[证实选错商户]
    F --> P[从申请沿类型边 BFS 反查]
    P --> O[起点为比价决策]
    V --> E[核对裁决与零订单]
    E --> UI[诊断面板]
    O --> UI
```

## 成本与约束

V 为节点数，E 为边数。索引、BFS、状态跟踪平均 O(V+E) 空间与时间，签名需 V 次，哈希依赖排序 O(Σ d log d)。业务截面至多三次建图和祖先遍历，不逐步骤查询、验签或全图 BFS。按关键点重复核对授权与意图，当前每任务 6 条基础读取加每判断点 2 条授权读取，按代码静态计数，未计事务控制。历史 review 仍会单独验证后续快照。若 H 个需定位的假设，最坏 O(H(V+E))，输出也随路径增长。商户和判断点有限。按 F 个特征计，TreeMap 归一化及差异比较 O(F log F)，空间 O(F)。仅选择参考任务时计算，第二条任务独立重建。前端并行加载图与诊断，按尾摘要匹配展示。

基线按初始意图和商户集合分组。完整验签、业务证据完整、前缀可执行、所有失败已恢复、授权合规、目标满足且副作用安全才可作为参考。特征保留授权版本、角色、动作、事件、类型边、来源、核心参数及实际影响，消去 ID 与时间，重试和重规划保留为可比较的差异。相同局部边多重集可能对应不同全局结构。一次对照没有概率含义。当前架构不处理外部支付、分布式身份、数据库整体回滚、审批多次替换和平台失陷。
