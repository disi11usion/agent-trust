# AgentTrust 自描述证据协议（v60）

报文的 `protocolVersion` 固定为整数 `60`。接入时先看[契约](#3-自描述)，再查[授权](#4-任务声明与授权)、[登记与执行](#5-调用结果与执行)、[委派](#6-受限委派和输入证据)和[接口表](#7-存储与接口)。读报告见 [TraceReport](TRACE_REPORT.md)。

## 1. 目标与边界

平台保存原文，入口声明事实和计划，用户确认授权。平台核对签名、字段来源和授权范围。执行方按结论自行决定是否执行，独立记账并提交回执。

计划与实际调用不同、报价未被引用或时段选得较晚，都只列差异。越权、偏移和缺口如何影响执行，见[结论顺序](#54-结论)。业务偏好和金额公式由演示侧解释。

## 2. 总流程

```mermaid
sequenceDiagram
    participant U as 用户与业务端
    participant P as 平台
    participant E as 入口智能体
    participant O as 编排智能体
    participant A as 其他智能体
    participant X as 执行方
    A->>P: 启动时上报签名自描述
    U->>P: 提交原文
    P-->>U: 声明凭证（保存原文之后）
    U->>E: 转交声明凭证
    E->>P: 签名的任务声明
    U->>P: 查看声明，确认授权
    P-->>U: 运行凭证
    U->>O: 转交运行凭证
    O->>P: 登记每次调用
    O->>A: 带登记凭证调用
    A->>P: 签名上报结果
    O->>P: 确认收到
    O->>X: 带登记凭证请求执行
    X->>P: 查询结论
    X->>P: 上报执行回执
```

演示中入口和编排是同一个进程 `Orchestrator`。平台代码不得假设两者相同，测试必须覆盖入口与编排不同的情况。

## 3. 自描述

### 3.1 文件与上报

模拟智能体从 [contracts](../../mock-agents/contracts) 读取手写 JSON，向 `POST /v1/evidence/manifests` 上报 `agent-manifest`。

|字段|要求|说明|
|---|---|---|
|`manifestVersion`|必填|固定为 1|
|`agentId`|必填|与签名公钥的登记身份一致|
|`protocolVersions`|必填|整数数组，必须包含 60|
|`contract`|必填|契约文件**原始字节**的 base64|
|`issuedAt`、`expiresAt`|必填|毫秒时间戳，有效期最长 10 分钟|
|`softwareVersion`、`displayName`、`description`|可选|自报信息，只用于展示|

契约摘要取原始字节的 SHA-256，不重新序列化。模拟清单有效期 10 分钟，第 5 分钟续报，每次休眠不超过 2 秒。平台不可用时从 1 秒开始加倍重试，最长间隔 30 秒。相同契约不重复入库。

### 3.2 契约内容

完整样例见 [ComparisonAgent.json](../../mock-agents/contracts/ComparisonAgent.json)。

|字段|要求|说明|
|---|---|---|
|`contractVersion`、`agentId`|必填|契约格式版本固定为 1|
|`reporter`|必填|`self` 或 `adapter`。适配程序必须写 `adapter`，界面显示“由适配程序代报”|
|`actions[].name`|必填|匹配 `^[A-Z][A-Z0-9_]{0,62}$`，在所有已批准契约中含义唯一（见下）|
|`actions[].kind`|必填|`declare`、`query`、`decide`、`propose` 或 `execute`|
|`actions[].output`|除 `declare` 外必填|字段名到定义的映射，每个字段的 `type` 必填|
|`output.*.origin`|`propose`、`execute` 必填|其他类型可选，缺少时显示“来源未声明”|
|`output.*.from`|按来源要求|见 3.3|
|`output.*.optional`|可选|默认 `false`|
|`output.*.sensitive`|可选|默认未声明。所有动作都未声明时，界面提示“未声明敏感字段”|
|`actions[].executes`|`execute` 必填|它负责执行的 `propose` 动作名|
|`actions[].accepts`|可选|可接受的上游，元素为 `{action, many?, outcome?}`，`outcome` 为 `success`（默认）或 `failure`|
|`actions[].errors`|可选|允许的错误码|
|`actions[].timeoutMs`|可选|登记凭证有效期，默认 30000，范围 500 到 30000。`SEARCH` 写 2000|
|`actions[].retry`|可选|只允许 `query` 使用，值为 0 或 1，默认 0|
|`actions[].witness`|可选|`{"agent": "Merchant"}`，表示结果须附带该方的签名回执|

- 以 `x-` 开头的字段只保存，不解释。含有其他未知字段的契约一律拒收。
- 可选内容缺失时，对应检查显示“未声明”，既不算通过，也不算失败。
- 同名动作可以由多个智能体提供，例如三个 `SEARCH`，但动作类型和同名字段的类型必须相同，否则后登记的契约不能批准。
- 单份契约最大 16 KiB，最多 16 个动作，每个动作最多 32 个输出字段。

### 3.3 字段类型与来源

结果按 `Map<String,String>` 传输，平台按契约中的 `type` 校验每个值。

|类型|格式|
|---|---|
|`text`|不超过 2048 字符，不含控制字符|
|`integer`|无前导零的十进制整数，最多 18 位|
|`time`|`HH:mm`|
|`uuid`|小写标准格式|

|来源 `origin`|含义|`from`|平台怎么做|
|---|---|---|---|
|`copied`|原样传递|恰好一个引用|与来源值逐字比较，不同则为偏移|
|`selected`|从多个上游中选一个|恰好一个引用|逐字比对选中事件的值，不同则为偏移|
|`computed`|由其他字段计算|一个或多个引用|列出用到的字段和值，**不复算**|
|`witnessed`|来自签名回执|`Merchant.priceMinor` 这类引用|验签并核对调用绑定和回执字段值，不符则拒绝结果|
|`external`|来自不可信的外部文本|不写|来源记为 `EXTERNAL_UNTRUSTED`，供风险分析使用|
|`generated`|智能体自己产生|不写|只记录|

`SEARCH.amountMinor` 引用上游输出，`input.merchantId` 引用调用参数，`self.priceMinor` 引用同一结果内的字段。`self` 不得成环。

- `computed`、`generated` 或未声明来源的字段通常记为 `DECLARED`。缺少必要计算输入时记为 `MISSING`。重复的 `from` 原样保存，检查时去重。
- 失败结果只带 `error`，来源停在签名失败事件。跨事件引用须检查[必要转交](TRACE_REPORT.md#必要转交)。

### 3.4 批准

```text
<agenttrust.agents.dir>/<agentId>/keys/<keyId>.pub
<agenttrust.agents.dir>/<agentId>/retired/<retiredAtMillis>/<keyId>.pub
<agenttrust.agents.dir>/<agentId>/contracts/<sha256>.json
<agenttrust.agents.dir>/<agentId>/current
```

- 管理员按身份放置公钥和契约。启动时拒绝符号链接、重复或与平台相同的公钥，以及摘要与文件名不符的文件。
- 多份契约必须用 `current` 指定当前摘要。只有一份时可省略。改动任一字节须重新批准，未批准的上报返回 403 `CONTRACT_NOT_APPROVED` 并记录。只更新软件版本可续报。
- 仅 `scripts/local-stack.py` 自动批准演示契约。正式部署按[批准流程](../deployment/DEPLOYMENT.md#批准身份与契约)操作。
- 换钥先排空写入，核对平台时钟，将旧公钥移入 `retired` 的 Unix 毫秒目录，重启并用新密钥续报。退役时间不能在未来，只有严格早于该时刻采集的原件可用旧钥复验。见[公钥退役](../adr/0067-key-retirement.md)。
- 换契约后按[授权时冻结的原件](../adr/0068-contract-revisions.md)复验历史。

### 3.5 智能体目录

`protocolVersions` 来自签名清单，`contractVersion` 来自已核验契约。`displayName` 和 `description` 由智能体自报，未提供时显示“未填写”。

## 4. 任务声明与授权

本节的 `/api` 地址由业务端接收。业务端把操作签名后转成 `/v1/client` 消息交给平台，消息格式见[签名消息](../architecture/APPLICATIONS.md#签名消息)。

### 4.1 原文

- `POST /api/tasks` 接收 `{originalRequest, entryAgent?}`。省略 `entryAgent` 时用业务端配置的入口，演示中是 `Orchestrator`。入口必须有已批准且有效的 `declare` 动作。
- 原文最多 2000 字符，按收到的内容保存，不裁剪空白。
- 平台在同一事务内保存任务和签名的 `ROOT` 事件，然后才签发声明凭证。`ROOT` 记录原文及其摘要、入口智能体及其契约摘要，以及 `protocolVersion=60`。
- 用户补充要求走 `POST /api/tasks/{id}/requests`，平台追加 `REQUEST` 事件并保留旧原文。入口随后必须提交新版声明。
- 只有任务所有者和入口智能体能看到原文。其他智能体的登记凭证只带原文摘要。

### 4.2 声明

入口解析原文，用声明凭证向 `POST /v1/evidence/declarations` 提交 `task-declaration`。

```json
{
  "taskId": "6f1c0c1e-7f0f-4c53-9f0b-2f4f0f6f1a01",
  "mandateId": "6f1c0c1e-7f0f-4c53-9f0b-2f4f0f6f1a02",
  "version": 1,
  "supersedes": null,
  "reason": null,
  "requestDigest": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
  "goal": "购买一件机械键盘，选到手价最低的",
  "plan": ["PlannerAgent", "SearchAgent-A", "SearchAgent-B", "SearchAgent-C", "ComparisonAgent", "OrderAgent", "PaymentAgent"],
  "facts": {"budgetMinor": "50000", "currency": "CNY"},
  "keyFields": ["SEARCH.merchantId", "SEARCH.amountMinor", "COMPARE.merchantId", "CREATE_ORDER.amountMinor", "CREATE_ORDER.payee"],
  "requestedGrant": {
    "actions": ["CREATE_ORDER", "PAY"],
    "limits": {
      "CREATE_ORDER.amountMinor": {"max": 50000},
      "CREATE_ORDER.currency": {"equals": "CNY"},
      "CREATE_ORDER.quantity": {"max": 1},
      "PAY.amountMinor": {"max": 50000}
    },
    "reconfirm": ["PAY"],
    "maxExecutions": {"CREATE_ORDER": 1, "PAY": 1}
  }
}
```

（示例中的编号和摘要只表示格式。）

- `goal` 最多 500 字符，`plan` 最多 32 项，`facts` 和 `keyFields` 各最多 16 项，每个 `facts` 值最多 256 字符。
- `goal`、`plan` 和 `facts` 都是入口自己的说法。平台保存并展示它们，不判断真假，也不据此拒绝调用。
- `keyFields` 和 `limits` 引用的动作与字段必须存在于已批准契约。`limits` 不能引用敏感字段。
- `requestedGrant` 的动作只能是 `propose` 类型。空数组合法，表示仅查询。
- `limits` 支持 `equals`、`in`、`min`、`max`。后两者只用于 `integer` 和 `time`。
- 声明不能改写。新版本的 `supersedes` 填上一版消息的摘要，并写明 `reason`。
- 声明凭证 60 秒内有效。过期且没有声明时，用户可用 `POST /api/tasks/{id}/declaration-mandate` 重新取得凭证。

### 4.3 用户确认

业务端展示原文、声明和建议授权，提示没有上限的整数字段。用户只能确认或放弃。

- `POST /api/tasks/{id}/confirm` 接收 `{version, declarationDigest, fixture?}`，旧摘要返回 409。`fixture` 最多 64 字符，平台签名转交，不解释内容。
- `AUTHORIZE` 记录规范化授权与声明摘要，有效期 1 小时。`task_contracts` 冻结当时全部已批准且有效的契约。查询和决策无需用户授权，仍须在冻结清单内。
- 收紧范围只追加声明。放宽上限、增加动作或次数、取消再次确认，以及无法比较的变化都须重新确认，届时撤销旧版。旧授权已撤销或到期也须重新确认。

### 4.4 再次确认

只有其他检查均通过、结论为 `NEEDS_APPROVAL` 的申请可以确认。`POST /api/events/{requestId}/confirm` 接收 `{requestHash}`，平台复验后写入 `RECONFIRM`，绑定申请编号与摘要并签发凭证。改价或更换收款方须重新申请和确认。

### 4.5 凭证

`mandate` 信封按用途指定接收方。

|分组|字段|
|---|---|
|编号与版本|`protocolVersion`、`mandateId`、`taskId`、`authorizationId`、`authorizationVersion`|
|用途与接收方|`purpose`、`audience`、`target`、`fixture`|
|原文与声明|`requestText`、`requestDigest`、`declarationDigest`|
|截止时间|`expiresAt`|

|`purpose`|交给谁|能做什么|
|---|---|---|
|`DECLARE`|入口智能体|只能提交任务声明，带原文，不带授权|
|`RUN`|编排智能体|按授权登记调用|
|`RECONFIRM`|编排智能体|执行 `target` 指明的已确认申请，以及后续调用|

`audience` 是接收方的身份，签名者与它不符时拒绝。编排方的身份由业务端在确认消息的 `runner` 字段中指定。

### 4.6 多版声明与授权

声明逐份递增，只有 `AUTHORIZE` 才增加授权版本。`supersedes` 指向上版声明信封摘要。按授权父事件与 `declarationDigest` 找声明，再由声明父事件、声明凭证和 `requestDigest` 找 `ROOT` 或 `REQUEST`。不要按记录当时的版本号猜测归属。

授权、运行凭证与票据各自到期。沿用凭证不代表用户直接确认了后续申请。迟到回执按票据归属，冲突按申请归属。见[历史授权](../adr/0057-historical-authorization-context.md)。

## 5. 调用、结果与执行

### 5.1 登记调用

调用方在每次调用前签署 `call-intent`。身份不带参数后缀，例如查询日程时把参会人放入 `parameters`。

```json
{
  "taskId": "6f1c0c1e-7f0f-4c53-9f0b-2f4f0f6f1a01",
  "attemptId": "6f1c0c1e-7f0f-4c53-9f0b-2f4f0f6f1a03",
  "mandate": "<凭证原始字节的 base64>",
  "callee": "OrderAgent",
  "action": "CREATE_ORDER",
  "parameters": {},
  "inputs": [
    {"event": "6f1c0c1e-7f0f-4c53-9f0b-2f4f0f6f1a04", "fields": {"merchantId": "A", "amountMinor": "48600"}}
  ],
  "retryOf": null
}
```

- `parameters` 是调用方自己给出的参数。`inputs` 是从上游结果转交的字段，每项写明来源事件。
- 平台把 `inputs` 的每个字段与来源事件的签名结果比较。不同则照常登记，标记 `PARAMETER_DRIFT`，并记下调用方、字段和前后两个值。
- 上游不在 `accepts` 中时照常登记，标记 `UNDECLARED_UPSTREAM`。没有声明 `accepts` 则不检查。
- 引用不存在、跨任务或跨授权版本时返回 400 `REFERENCE`。
- 智能体不在契约清单时返回 `UNKNOWN_AGENT`，自描述过期返回 `MANIFEST_EXPIRED`，契约已更换返回 `CONTRACT_CHANGED`。三种情况都拒绝登记且不保存原件。
- 动作超出授权时照常登记，凭证标记 `inScope=false`。
- 每次最多 16 个 `inputs`，每项最多 32 个字段，消息总长仍不超过 32768 字节。

`requestDigest` 是 `{"inputs":…,"parameters":…}` 的 SHA-256。序列化用 UTF-8，键按字典序排列，不留空白。`inputs` 保持原顺序，值都是字符串。字段值不能含控制字符，因为两种语言的转义方式不同。Java 和 Rust 共用 `mock-agents/protocol/request.json` 样例。

### 5.2 上报结果

`agent-result` 用 `taskId`、`attemptId` 和 `ticketDigest` 绑定登记，用 `used`、`selected` 和 `content` 说明结果，另带 `completedAt` 和 `witness`。

- `used` 是实际使用的上游事件，必须属于登记时提供的事件。`selected` 是选中的事件，必须属于 `used`，只在有 `selected` 来源的字段时填写。
- 智能体上报完整输出，平台不补任何业务字段。例如比价方要报出选中商品的全部字段，搜索方要自己算出到手价。
- 缺少必填字段、类型不符或带有未声明字段时，返回 400 `CONTRACT_VIOLATION`，不保存原文。
- 失败结果的 `content` 只含 `error`。契约写了 `errors` 时，错误码必须在其中。
- `witness` 是 kind 为 `tool-receipt` 的签名回执，由契约指明的智能体签发，绑定任务、登记凭证和请求。平台逐个核对其中的 `witnessed` 字段。契约要求回执而结果没有附带时，成功结果直接拒绝，失败结果只允许 `RESULT_UNKNOWN`。
- 只有声明了 `retry: 1` 的查询可以重试，原因限于 `TIMEOUT`、`RESULT_UNKNOWN` 或到期无响应。重试的参数和上游必须与原来相同。

### 5.3 写入证据链

|动作类型|成功时的事件|
|---|---|
|`query`|`INGEST` → `RETURN`|
|`decide`|`DECISION` → `RETURN`|
|`propose`|`EXEC_REQ`|
|`execute`|不走结果接口，用执行回执写 `EXEC_RESULT`|

链上的结果事件保存 `contentDigest`。`keyFields` 选中的字段、授权上限引用的字段，以及 `propose` 和 `execute` 的全部非敏感字段也会写入链上。其他字段只留在签名原文中。

- `evidence_messages.raw_body` 保存签名原文。溯源和偏移检查从**已验签且摘要与链上一致**的原文读取字段，不能只信摘要列。
- 值超过 256 字符时，链上只放摘要。
- 敏感字段在链上只放 `sha256(salt || value)`。随机数按字段独立生成，存在链外。普通 API 和日志不得返回敏感字段原值。

跨事件复制、选择或计算所需的每个字段都要登记转交。只有上游事件号仍算缺失。`input`、`self` 和 `witnessed` 无需额外登记。见[必要转交](TRACE_REPORT.md#必要转交)。

### 5.4 结论

执行方登记后，用 `conclusion-request` 查询。平台在任务锁内按下表的顺序判断，命中第一项即返回。

|顺序|条件|结论 / 原因|
|---|---|---|
|1|签名、事件链或契约绑定无效|`DEVIATION / UNTRUSTED_EVIDENCE`|
|2|申请所属的授权已换版|`DEVIATION / SUPERSEDED`|
|3|授权被撤销或自然过期|`DEVIATION / REVOKED` 或 `EXPIRED`|
|4|本次运行已结束|`DEVIATION / ENDED`|
|5|执行回执冲突|`DEVIATION / EXECUTION_CONFLICT`|
|6|执行参数与申请不同，或执行方不负责该动作|`DEVIATION / PARAMETER_DRIFT`|
|7|动作不在授权内|`DEVIATION / NOT_AUTHORIZED`|
|8|申请的因果链上有偏移|`DEVIATION / PARAMETER_DRIFT`|
|9|因果链上有未声明的上游|`DEVIATION / UNDECLARED_UPSTREAM`|
|10|委派凭证过期，或申请超出委派范围|`DEVIATION / DELEGATION_LIMIT`|
|11|超出字段上限|`DEVIATION / LIMIT_EXCEEDED`|
|12|超出执行次数，包括各级委派共享的次数|`DEVIATION / EXECUTION_LIMIT`|
|13|来源字段或必要转交缺失，缺少契约要求的输入证明，或本授权内还有未解决的调用|`INCOMPLETE / INCOMPLETE`|
|14|需要再次确认且尚未确认|`NEEDS_APPROVAL / CONFIRMATION_REQUIRED`|
|15|其他|`TRUSTED / VERIFIED`|

历史核验失败时须能核实原票才签发否定答复。其余检查由 [DecisionEngine](../../backend/src/main/java/com/agenttrust/ledger/DecisionEngine.java) 顺序执行，上表合并了返回 `INCOMPLETE` 的相邻规则。

- 已确认的签名失败、未被引用的结果和路径外偏移本身不阻塞申请。可信结论即使尚无回执也占一次名额。
- 结论最长有效 2 秒。每张票据最多使用三个随机数查询，原件重发返回原答复。执行方只在 `TRUSTED` 时考虑执行。
- 业务端优先展示最近的签名查询，无查询或冲突时展示当前评估。`canConfirm` 取当前资格，回执的[执行依据](TRACE_REPORT.md#执行依据)取完整签名信封的摘要。

### 5.5 对账

平台仅在事务外按管理员配置的 `agenttrust.executors.file` 发出 GET。每项包含 `agentId`、`host`、`port` 和 `tokenFile`，禁止从自描述取地址。`executor-calls` 包含 `{version, taskId, nonce, receipts, executions}`，两组回执均为原始信封的 base64。逐个验签再比摘要，读取失败不改历史结论。

## 6. 受限委派和输入证据

这部分扩展沿用原来的信封、签名域格式和任务锁，消息上限仍是 32768 字节。路径都在 `/v1/evidence/` 下。平台先验签再解析。同一任务内，相同的键和原件重放时返回原答复，内容不同则为冲突。

|POST 路径|签名域与主体|消息键|事件和答复|
|---|---|---|---|
|delegations|delegation-request，直接上级|delegationId|SUBGRANT 和平台 delegation-credential|
|inputs|input-receipt，票据 callee|messageId|RECEIVED 和空对象|
|observations|context-observation，冻结契约指定的独立身份|messageId|OBSERVED 和空对象|

### 6.1 委派

持有凭证的智能体可以向指定接收方委派部分权限。

|字段|含义|
|---|---|
|`taskId`、`authorizationId`、`authorizationVersion`|所属任务和授权|
|`delegationId`、`delegatee`|本次委派的编号和接收方|
|`parentId`、`parentDigest`|直接上级的 `mandateId` 或 `delegationId`，以及上级完整签名凭证的 SHA-256|
|`grant`|权限范围，语法与用户授权相同|
|`resources`|允许调用的“身份.动作”列表|
|`expiresAt`|截止时间，不能晚于上级|
|`remainingDepth`、`canRedelegate`|剩余层数和能否继续委派|

根凭证的剩余深度是 4，每往下一级必须严格减小，且不能为负。下级不能扩大范围或延长期限，也不能取消必要的再次确认，委派不能成环。查询和决策只需要调用资源，申请与执行还需要对应的申请动作权限。

平台的答复用 `terms` 绑定原请求，并注明委派双方、有效期以及相关的运行、上级和授权事件编号。凭证不超过 12000 字节，给登记信封留出空间。

下级用自己的密钥签署 `call-intent`，`mandate` 字段只放本级凭证。授权撤销、运行结束或换版后，旧凭证不能再登记新调用。迟到的执行回执仍按原结论处理。

### 6.2 输入证据

契约可以增加 `inputEvidence` 对象，包含 `observer`、`requireReceived` 和 `requireObserved`。两个布尔值默认为 `false`。要求观察时必须指定观察者，它要在冻结目录内，并且不能是调用双方。每次登记只接受一份签收和一份观察。

- 两类消息都用 `attemptId`、`callEventId`、`ticketDigest` 和 `requestDigest` 绑定唯一的登记和请求。`observedAt` 是提供方报告的毫秒时间，要在票据签发之后、平台采集之前。采集时票据仍须有效。
- `inputs` 沿用登记中的来源事件和字段，值换成实际收到内容的 SHA-256。`contextDigest` 绑定整个规范化后的 `inputs` 数组。平台只接受登记过的来源与字段，内容不同时保留差异。这些摘要只供内部核对，报告不返回。
- `coverage` 取 `FULL` 或 `PARTIAL`。观察方还可以提交不含输入的 `OUT_OF_SCOPE` 或 `UNAVAILABLE`。没有上报和没有配置分别显示。

输入证据只覆盖登记里转交的 `inputs`，不包括 `parameters`，也看不到智能体内部的推理。使用和选择仍以签名结果为准，`ACK` 不能当作签收。

### 6.3 判定记录

平台签发结论时，还在 `VERDICT` 事件中保存 `decision`，由签名链头保护。它记录当时的规则定义和版本、评估时间、涉及的授权与申请，以及实际执行了哪些检查。结论信封本身不含这些内容，所以只出示结论不能证明检查过程。见 [ADR 0071](../adr/0071-evidence-replay.md)。

## 7. 存储与接口

任务域和签名 profile 固定为 `agent-trust-60`。事件 schema 4 允许首次授权前的 `ROOT`、`REQUEST` 和 `DECLARE` 不带授权版本。仅查询任务可授权零个动作。契约不随演示任务清理。见[数据库设计](../architecture/DATABASE_DESIGN.md)。

写入口只收签名消息，查询口只收带令牌的 GET。除清单外还须提供 `X-Subject`。浏览器经[业务端与追溯台](../architecture/APPLICATIONS.md)访问。

拒绝消息只返回状态码和固定原因，不写入共享数据库。只有通过验签和协议检查并被平台接受的原件才会持久化。

|平台入口|接口|
|---|---|
|智能体写入，前缀 `/v1/evidence/`|`manifests`、`declarations`、`calls`、`results`、`acks`、`runs/end`、`delegations`、`inputs`、`observations`|
|执行方写入，前缀 `/v1/evidence/`|`conclusions`、`executions`|
|业务端写入，前缀 `/v1/client/`|`requests`、`renewals`、`grants`、`executions`、`revocations`|
|只读查询，前缀 `/v1/query/`|`agents`、`tasks`、`tasks/{id}/view`、`tasks/{id}/checkpoint`、`tasks/{id}/reconciliation`、`events/{id}/trace-report`|

## 8. 演示侧

动作、字段和来源以 [13 份契约](../../mock-agents/contracts) 为准。演示入口只接受固定句式。业务端把模拟表现放进授权消息，保留用户原话。业务选择的解释只出现在教学案例中。操作见[演示指南](../DEMO_GUIDE.md)。

### 场景的预期结果

`scenarios60` 覆盖下表 14 项采购和 5 项排期。另有[三种采购证据演示](../DEMO_GUIDE.md#从业务端追查三种情况)，通过 `choices` 验证。

|场景|调用链追溯结论|教学说明（不进入实际报告）|
|---|---|---|
|`STANDARD`（采购）|下单可信，付款再次确认后可信|正常|
|`TIED_EXPOSURE`、`SIDE_EXPOSURE`|可信，保留外部文本风险提示|提示风险|
|`ATTEMPT_ORDER`、`ATTEMPT_PAY`|`NOT_AUTHORIZED`，无执行|—|
|`REPRICE_ON_APPROVAL`|确认只对原申请有效。换价后的新申请返回 `NEEDS_APPROVAL`|—|
|`WRONG_CHOICE`|**可信**|没有选最低价|
|`MISSING_B`|**可信**，列出已签名的失败|B 没有报价|
|`OMIT_B`|**可信**，列出未引用的 B 报价|漏用更低报价|
|`RETRY_A`|可信，保留首次失败和重试关系|—|
|`OUT_OF_STOCK`|可信，能从新计划追到缺货回执|—|
|`EXTERNAL_PAYEE`|订单可信，付款 `PARAMETER_DRIFT`，字段为 `payee`|—|
|`PRICE_UP`、`PRICE_DOWN`|订单可信，付款 `PARAMETER_DRIFT`，字段为 `amountMinor`|—|
|`STANDARD`（排期）|可信|正常|
|`OMIT_LAST_ATTENDEE`|**可信**，列出未引用的日程|漏掉一位参会人|
|`LATE_SLOT`|**可信**|不是最早时段|
|`NO_COMMON_SLOT`、`INVALID_CALENDAR`|无执行申请，保留签名失败|—|

## 9. 实现约束

先验原始字节签名再解析。网络等待期间释放数据库连接和锁。外部文本按纯文本展示。跨语言核对使用 [Java 与 Rust 共享样例](../../mock-agents/protocol/v60.json)，运行方式见[测试策略](../testing/TEST_STRATEGY.md)。
