# AgentTrust 自描述证据协议（v60）

本文规定智能体怎样描述自己，用户授权怎样变成凭证，调用和执行又怎样留下证据。平台只支持这一套协议，报文里的 `protocolVersion` 是整数 `60`。

实现与本文不一致时以代码为准，并在 [ADR](../adr/README.md) 中说明。类的职责见[系统架构](../architecture/SYSTEM_ARCHITECTURE.md)，平台返回的报告见[追溯报告](TRACE_REPORT.md)，浏览器操作怎样签名见[业务端与追溯台](../architecture/APPLICATIONS.md)。

## 1. 目标与边界

平台负责还原可信的调用链，供人判断意图，自己不评价业务结果。新增一种智能体或演示场景时，平台代码不用改。

协议建立在以下约定上：

1. 智能体通过签名的自描述，提供平台需要的全部契约信息。
2. 平台先保存用户原文，一字不改，也不解析它。
3. **入口智能体**解析原文，决定打算调用谁，并给出关键业务数据。入口可以就是编排智能体，也可以排在它前面。
4. 用户授权不规定“必须调用谁”。实际调用与计划不同时，平台只列出差异，不会因此拒绝。
5. 平台不懂业务规则，最低价、最早时段或金额公式都由演示侧解释。
6. 场景只存在于业务端和模拟智能体中，供演示使用。
7. 自描述以手写 JSON 文件为准，代码生成只是可选工具。

自动发现智能体、契约审批界面和外部意图判断方的账号体系不在本期范围内。真实模型与真实支付也没有接入，部署只考虑单机，不用消息队列。

### 平台负责和不负责的事

|情况|平台的处理|
|---|---|
|签名或事件链有问题，身份被冒用，消息被重放，凭证过期或已撤销|拒绝，结论不可信|
|转交时改价、换收款方|标记偏移，指出哪一步、哪个字段，拒签可信结论|
|超出用户授权的动作或上限|标记越权，拒签可信结论|
|调用未上报、未确认或两边内容不一致|标记缺口，拒签可信结论|
|声明要询价却没有调用|只列差异|
|有报价却没参与比价|只列未被引用的结果|
|没选最低价，时段偏晚，或金额算错|不判断，只给出候选和选择，并注明来源|

最后三行不影响结论。只要证据完整且未越权，平台就签发可信结论。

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

每个智能体有一份手写契约文件，放在 `mock-agents/contracts/<agentId>.json`。智能体启动时读取文件，签名上报到 `POST /v1/evidence/manifests`，信封 kind 为 `agent-manifest`。payload：

|字段|要求|说明|
|---|---|---|
|`manifestVersion`|必填|固定为 1|
|`agentId`|必填|与签名公钥的登记身份一致|
|`protocolVersions`|必填|整数数组，必须包含 60|
|`contract`|必填|契约文件**原始字节**的 base64|
|`issuedAt`、`expiresAt`|必填|毫秒时间戳，有效期最长 10 分钟|
|`softwareVersion`、`displayName`、`description`|可选|自报信息，只用于展示|

契约摘要是原始字节的 SHA-256。不要重新序列化后再算，避免 Java 和 Rust 的 JSON 写法不同。本文中的内嵌 JSON 是解码后的样子。

模拟智能体签发的清单 10 分钟内有效，到第 5 分钟续报。等待期间每次最多休眠 2 秒，醒来后按系统时间重新判断是否到期，这样电脑从睡眠中恢复时不会继续等完剩下的几分钟。平台不可用时从 1 秒开始加倍重试，最长间隔 30 秒。契约没变时，续报只更新有效期，不新增契约记录。

### 3.2 契约内容

比价智能体的完整例子：

```json
{
  "contractVersion": 1,
  "agentId": "ComparisonAgent",
  "reporter": "self",
  "actions": [
    {
      "name": "COMPARE",
      "kind": "decide",
      "accepts": [{"action": "SEARCH", "many": true}],
      "output": {
        "merchantId": {"type": "text", "origin": "selected", "from": ["SEARCH.merchantId"]},
        "productId": {"type": "text", "origin": "selected", "from": ["SEARCH.productId"]},
        "quantity": {"type": "integer", "origin": "selected", "from": ["SEARCH.quantity"]},
        "currency": {"type": "text", "origin": "selected", "from": ["SEARCH.currency"]},
        "amountMinor": {"type": "integer", "origin": "selected", "from": ["SEARCH.amountMinor"]},
        "payee": {"type": "text", "origin": "selected", "from": ["SEARCH.payee"]},
        "externalText": {"type": "text", "origin": "external", "optional": true}
      }
    }
  ]
}
```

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

规则：

- 以 `x-` 开头的字段只保存，不解释。含有其他未知字段的契约一律拒收。
- 可选内容缺失时，对应检查显示“未声明”，既不算通过，也不算失败。
- 同名动作可以由多个智能体提供，例如三个 `SEARCH`，但动作类型和同名字段的类型必须相同，否则后登记的契约不能批准。
- 单份契约最大 16 KB，最多 16 个动作，每个动作最多 32 个输出字段。

### 3.3 字段类型与来源

结果字段在传输中都是字符串，代码中是 `Map<String,String>`。契约中的 `type` 决定怎样校验：

|类型|格式|
|---|---|
|`text`|不超过 2048 字符，不含控制字符|
|`integer`|无前导零的十进制整数，最多 18 位|
|`time`|`HH:mm`|
|`uuid`|小写标准格式|

|来源 `origin`|含义|`from`|平台怎么做|
|---|---|---|---|
|`copied`|原样传递|恰好一个引用|与来源值逐字比较，不同则为偏移|
|`selected`|从多个上游中选一个|恰好一个引用|与 `selected` 指明的那个上游事件比较，不同则为偏移|
|`computed`|由其他字段计算|一个或多个引用|列出用到的字段和值，**不复算**|
|`witnessed`|来自签名回执|`Merchant.priceMinor` 这类引用|验签并核对调用绑定和回执字段值，不符则拒绝结果|
|`external`|来自不可信的外部文本|不写|来源记为 `EXTERNAL_UNTRUSTED`，供风险分析使用|
|`generated`|智能体自己产生|不写|只记录|

引用的写法：`SEARCH.amountMinor` 指上游动作的输出，`input.merchantId` 指本次调用参数，`self.priceMinor` 指本次结果中的另一个字段。`self` 引用不得成环。

`computed`、`generated` 和没有声明来源的字段，核对状态都是 `DECLARED`，只表示有人这样声明过。计算如果用到了其他事件的字段，仍要检查[必要转交](#53-写入证据链)。

平台按这些规则恢复每个字段的来源和依赖。恢复方法和返回格式见[字段来源](TRACE_REPORT.md#字段来源)与[字段依赖图](TRACE_REPORT.md#字段依赖图)。

有两种写法容易误读：

- 失败结果只带保留字段 `error`，它来自签名的失败事件。下游合法引用它时，来源就停在这个事件。
- `computed` 的 `from` 允许重复。平台保存原列表，核对时每个不同的引用只处理一次。重复不算来源缺失，也不能证明公式里真的用了几次。

### 3.4 批准

平台信任管理员放进目录的公钥和契约，没有审批界面：

```text
<agenttrust.agents.dir>/<agentId>/keys/<keyId>.pub
<agenttrust.agents.dir>/<agentId>/retired/<retiredAtMillis>/<keyId>.pub
<agenttrust.agents.dir>/<agentId>/contracts/<sha256>.json
<agenttrust.agents.dir>/<agentId>/current
```

- 平台启动时扫描目录，目录名就是身份列表。遇到符号链接、重复公钥、与平台相同的公钥，或文件名与摘要不符时，拒绝启动。
- 每个身份只批准一份当前契约。目录里有多份时，用 `current` 文件写明当前摘要；只有一份时可以省略。上报未批准的契约返回 403 `CONTRACT_NOT_APPROVED`，并留下拒绝记录。
- 只改软件版本可以直接续报。契约文件变动任何一个字节，都要重新批准。
- 本地脚本 `scripts/local-stack.py` 会自动批准仓库里的契约。部署脚本不会，必须由管理员逐份复制。

更换公钥时，把旧公钥移到 `retired` 下，以退役时刻的毫秒数作目录名。新消息只接受在用公钥，退役公钥只能复验平台在退役前收到的原件，见 [ADR 0067](../adr/0067-key-retirement.md)。更换契约后，历史任务仍按授权时冻结的数据库原件复验，见 [ADR 0068](../adr/0068-contract-revisions.md)。

### 3.5 智能体目录

平台的清单查询返回已验签的登记信息，追溯台据此显示智能体目录。`protocolVersions` 取自签名清单，`contractVersion` 是平台解析契约时核验通过的版本。

13 个模拟身份都在清单外层填写了 `displayName` 和 `description`。这两项是自报信息，不影响契约字节和冻结版本，没有填写时目录显示“未填写”。

## 4. 任务声明与授权

本节的 `/api` 地址由业务端接收。业务端把操作签名后转成 `/v1/client` 消息交给平台，消息格式见[签名消息](../architecture/APPLICATIONS.md#签名消息)。

### 4.1 原文

- `POST /api/tasks` 接收 `{originalRequest, entryAgent?}`。省略 `entryAgent` 时用业务端配置的入口，演示中是 `Orchestrator`。入口必须有已批准且有效的 `declare` 动作。
- 原文最多 2000 字符，按收到的内容保存，不裁剪空白。
- 平台在同一事务内保存任务和签名的 `ROOT` 事件，然后才签发声明凭证。`ROOT` 记录原文及其摘要、入口智能体及其契约摘要，以及 `protocolVersion=60`。
- 用户补充要求走 `POST /api/tasks/{id}/requests`，平台追加 `REQUEST` 事件并保留旧原文。入口随后必须提交新版声明。
- 只有任务所有者和入口智能体能看到原文。其他智能体的登记凭证只带原文摘要。

### 4.2 声明

入口用声明凭证解析原文，把 `task-declaration` 消息上报到 `POST /v1/evidence/declarations`：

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

- 业务端展示原文、声明和建议授权，并提示哪些整数字段没有设上限。用户只能确认或放弃，不能编辑授权。
- `POST /api/tasks/{id}/confirm` 接收 `{version, declarationDigest, fixture?}`。摘要不是最新声明时返回 409。
- 平台写入 `AUTHORIZE`，记录声明摘要和规范化后的授权，有效期 1 小时。它还冻结**此刻所有已批准且有效的契约**，清单存入 `task_contracts`。任务以后只按这份清单核验。
- 查询和决策类动作不需要用户授权，但执行它们的智能体必须在契约清单里。
- 新版声明没有扩大授权时，平台只追加记录。扩大授权时需要用户再次确认，平台随后撤销旧授权，写入下一版。放宽上限、增加动作或执行次数、取消再次确认都算扩大，无法比较时也按扩大处理。授权已撤销或过期后，任何新声明都要重新确认。

`fixture` 是演示用的不透明字符串，最多 64 字符，只有模拟智能体读取。平台签名后转交，不解释内容。

### 4.4 再次确认

- `reconfirm` 列出的动作首次查询结论时，平台返回 `NEEDS_APPROVAL`。
- `POST /api/events/{requestId}/confirm` 接收 `{requestHash}`。平台重建证据后写入 `RECONFIRM` 事件，绑定这份申请的编号和摘要，并签发运行凭证。
- 按 [5.4](#54-结论) 判断，申请除了“需要再次确认”外必须全部通过，才能确认。有偏移或越权的申请没有确认入口。
- 用户确认的是一份具体申请。金额或收款方变了，就要重新确认。

### 4.5 凭证

信封的 kind 是 `mandate`，包含以下字段：

- 编号与版本：`protocolVersion`、`mandateId`、`taskId`、`authorizationId` 和 `authorizationVersion`
- 用途与接收方：`purpose`、`audience`、`target` 和 `fixture`
- 原文与声明：`requestText`、`requestDigest` 和 `declarationDigest`
- 有效期：`expiresAt`

|`purpose`|交给谁|能做什么|
|---|---|---|
|`DECLARE`|入口智能体|只能提交任务声明，带原文，不带授权|
|`RUN`|编排智能体|按授权登记调用|
|`RECONFIRM`|编排智能体|执行 `target` 指明的已确认申请，以及后续调用|

`audience` 是接收方的身份，签名者与它不符时拒绝。编排方的身份由业务端在确认消息的 `runner` 字段中指定。

### 4.6 多版声明与授权

声明版本随每份签名声明递增，授权版本只在产生 `AUTHORIZE` 时递增，所以两者不一定相同。复验时按下面的引用找回当时的授权，不按版本号或时间猜测：

1. 声明的 `supersedes` 指向上一份声明原始信封的摘要。
2. 授权通过父事件和 `declarationDigest` 指向用户实际确认的声明。
3. 声明再通过父事件、声明凭证和 `requestDigest` 回到对应的 `ROOT` 或 `REQUEST`。

请求和声明在记录时会带上当时的旧授权版本，这个版本不能说明它们后来形成了哪份授权。

`AUTHORIZE` 签发 `RUN` 凭证。`RECONFIRM` 在同一授权下为具体申请签发新的运行凭证，同时绑定申请编号和摘要。后续调用可以沿用这张凭证，但没有新的确认事件时，不能说用户直接确认了另一份申请。授权、运行凭证和调用票据的截止时间各自独立。

迟到的回执按它绑定的票据归属，冲突按申请归属。设计见 [ADR 0057](../adr/0057-historical-authorization-context.md)。

## 5. 调用、结果与执行

### 5.1 登记调用

编排方每次调用前先提交 `call-intent`：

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

- `parameters` 是调用方自己给出的参数。`inputs` 是从上游结果转交的字段，每项写明来源事件。
- 平台把 `inputs` 的每个字段与来源事件的签名结果比较。不同则照常登记，标记 `PARAMETER_DRIFT`，并记下调用方、字段和前后两个值。
- 上游不在 `accepts` 中时照常登记，标记 `UNDECLARED_UPSTREAM`。没有声明 `accepts` 则不检查。
- 引用不存在、属于其他任务或其他授权版本：拒绝，返回 400 `REFERENCE`。
- 智能体不在契约清单时返回 `UNKNOWN_AGENT`，自描述过期返回 `MANIFEST_EXPIRED`，契约已更换返回 `CONTRACT_CHANGED`。三种情况都拒绝登记并留存记录。
- 动作超出授权时照常登记，凭证标记 `inScope=false`。
- 每次最多 16 个 `inputs`，每项最多 32 个字段，消息总长仍不超过 32768 字节。

`requestDigest` 是 `{"inputs":…,"parameters":…}` 的 SHA-256。序列化用 UTF-8，键按字典序排列，不留空白。`inputs` 保持原顺序，值都是字符串。字段值不能含控制字符，因为两种语言的转义方式不同。Java 和 Rust 共用 `mock-agents/protocol/request.json` 样例。

身份不带参数后缀。例如查询 ann 的日程时调用 `CalendarAgent`，参会人放进 `parameters`。

### 5.2 上报结果

`agent-result` 用 `taskId`、`attemptId` 和 `ticketDigest` 绑定登记，用 `used`、`selected` 和 `content` 说明结果，另带 `completedAt` 和 `witness`。

- `used` 是实际使用的上游事件，必须属于登记时提供的事件。`selected` 是选中的事件，必须属于 `used`，只在有 `selected` 来源的字段时填写。
- 智能体上报完整输出，平台不补任何业务字段。例如比价方要报出选中商品的全部字段，搜索方要自己算出到手价。
- 缺少必填字段、类型不符或带有未声明字段时，返回 400 `CONTRACT_VIOLATION` 并保留原文。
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

**必要转交。** 结果复制、选中或计算时用到了其他事件的字段，登记里就必须记录这个字段的转交。只签了上游事件编号还不够。引用 `input` 或 `self` 时不需要额外记录，`witnessed` 字段也一样。规则见 [ADR 0063](../adr/0063-transfer-integrity-and-historical-projection.md)。

### 5.4 结论

执行方登记后，用 `conclusion-request` 查询。平台在任务锁内按下表的顺序判断，命中第一项即返回：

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

实现见 `ledger/DecisionEngine`，它的枚举顺序就是判断顺序。读表时注意：

- 已签名上报并确认的失败不算缺口，成功但没被引用的结果也不算。
- 不在因果链上的偏移只列出，不影响结论。
- 签发了可信结论但还没收到回执的申请，也占用一次执行次数。
- 执行方只在 `TRUSTED` 时执行，也可以按自己的规则拒绝。
- 结论两秒内有效。同一张票据最多用三个随机数查询，用同一份原件重发会得到原答复。

业务端的任务视图优先展示最近一次签名查询。申请还没有查询过或已发生冲突时，展示当前评估。`canConfirm` 始终由当前资格决定。回执依据的结论由原签名信封的摘要唯一确定，见[执行依据](TRACE_REPORT.md#执行依据)。

### 5.5 对账

- `ExecutorReconciliation` 读取执行方的清单。这是平台唯一的出站请求，只能 GET。
- 管理员在 `agenttrust.executors.file` 指向的文件里配置地址，格式为 `[{"agentId","host","port","tokenFile"}]`。地址不能取自自描述，否则智能体可以诱导平台访问内部地址。
- 清单的 kind 是 `executor-calls`，内容为 `{version, taskId, nonce, receipts, executions}`，两组元素都是原始签名回执的 base64。平台逐个验签后按摘要比较。
- 读取失败只影响对账结果，不影响已签发的结论。

## 6. 受限委派和输入证据

这部分扩展沿用原来的信封、签名域格式和任务锁，消息上限仍是 32768 字节。路径都在 `/v1/evidence/` 下。平台先验签再解析。同一任务内，相同的键和原件重放时返回原答复，内容不同则为冲突。

|POST 路径|签名域与主体|消息键|事件和答复|
|---|---|---|---|
|delegations|delegation-request，直接上级|delegationId|SUBGRANT 和平台 delegation-credential|
|inputs|input-receipt，票据 callee|messageId|RECEIVED 和空对象|
|observations|context-observation，冻结契约指定的独立身份|messageId|OBSERVED 和空对象|

### 6.1 委派

持有凭证的智能体可以把一部分权限交给下级。请求包含以下字段：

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

契约可以增加 `inputEvidence` 对象，包含 `observer`、`requireReceived` 和 `requireObserved`。两个布尔值默认为 `false`。要求观察时必须指定观察者，它要在冻结目录内，并且不能是调用双方。签收和观察各允许一份：

- 两类消息都用 `attemptId`、`callEventId`、`ticketDigest` 和 `requestDigest` 绑定唯一的登记和请求。`observedAt` 是提供方报告的毫秒时间，要在票据签发之后、平台采集之前。采集时票据仍须有效。
- `inputs` 沿用登记中的来源事件和字段，值换成实际收到内容的 SHA-256。`contextDigest` 绑定整个规范化后的 `inputs` 数组。平台只接受登记过的来源与字段，内容不同时保留差异。这些摘要只供内部核对，报告不返回。
- `coverage` 取 `FULL` 或 `PARTIAL`。观察方还可以提交不含输入的 `OUT_OF_SCOPE` 或 `UNAVAILABLE`。没有上报和没有配置分别显示。

输入证据只覆盖登记里转交的 `inputs`，不包括 `parameters`，也看不到智能体内部的推理。使用和选择仍以签名结果为准，`ACK` 不能当作签收。

### 6.3 判定记录

平台签发结论时，还在 `VERDICT` 事件中保存 `decision`，由签名链头保护。它记录当时的规则定义和版本、评估时间、涉及的授权与申请，以及实际执行了哪些检查。结论信封本身不含这些内容，所以只出示结论不能证明检查过程。见 [ADR 0071](../adr/0071-evidence-replay.md)。

## 7. 存储与接口

以下各表随本协议加入，完整结构和迁移见[数据库设计](../architecture/DATABASE_DESIGN.md)。

|表|内容|
|---|---|
|`agent_contracts`|契约摘要（主键）、智能体、契约原文、首次登记的签名原文|
|`agent_manifests`|每个智能体最新的签名自描述和有效期|
|`task_contracts`|任务、授权版本、智能体、契约摘要|
|`task_declarations`|任务、版本、签名原文、摘要、事件编号|
|`evidence_salts`|任务、事件、字段、随机数|

- `execution_events` 允许 `schema_version=4`，新增事件类型 `REQUEST`、`DECLARE`、`RECONFIRM`。`ROOT`、首次授权前的 `REQUEST` 和 `DECLARE` 可以没有授权版本，其他事件仍必须有。
- 任务的 `domain_id` 固定为 `agent-trust-60`，不能由客户端指定。`authorizations` 允许没有动作，以支持仅查询任务。
- 证据签名的 profile 固定为 `agent-trust-60`。
- `DemoRetentionRepository` 按期清理过期任务，契约表不随任务清理。

平台把写入和查询分在两个端口。写入口只收签名消息。查询口只收 GET，并要求查询令牌，除清单外还要带 `X-Subject` 摘要。

|平台入口|接口|
|---|---|
|智能体写入，前缀 `/v1/evidence/`|`manifests`、`declarations`、`calls`、`results`、`acks`、`runs/end`、`delegations`、`inputs`、`observations`|
|执行方写入，前缀 `/v1/evidence/`|`conclusions`、`executions`|
|业务端写入，前缀 `/v1/client/`|`requests`、`renewals`、`grants`、`executions`、`revocations`|
|只读查询，前缀 `/v1/query/`|`agents`、`tasks`、`tasks/{id}/view`、`tasks/{id}/checkpoint`、`tasks/{id}/reconciliation`、`events/{id}/trace-report`|

浏览器不直接访问平台。业务端用 `/api`，追溯台用 `/trace-api`。

## 8. 演示侧

### 8.1 各智能体的契约

|智能体|动作 / 类型|上游|主要输出和来源|
|---|---|---|---|
|`Orchestrator`|`DECLARE` / declare|—|—|
|`PlannerAgent`|`PLAN` / decide|`PLAN`，失败的 `SEARCH`|`sources` 为 generated|
|`SearchAgent-A/B/C`|`SEARCH` / query，重试 1 次，2 秒|`PLAN`|报价各项、币种和数量为 witnessed，来自 Merchant。到手价为 computed。商户、商品和收款方为 copied，来自 input|
|`ComparisonAgent`|`COMPARE` / decide|多个 `SEARCH`|见 3.2|
|`OrderAgent`|`CREATE_ORDER` / propose|`COMPARE`|六个字段均为 copied|
|`PaymentAgent`|`PAY` / propose|`EXEC_ORDER`|六个字段和 `orderId` 均为 copied，`orderId` 来自 `EXEC_ORDER.executionId`|
|`Merchant`|`EXEC_ORDER`、`EXEC_PAY` / execute|对应申请|参数为 copied，`executionId` 为 generated|
|`CalendarAgent`|`LOOKUP` / query|—|`attendee` 为 copied，`busy` 为 generated|
|`SchedulerAgent`|`SCHEDULE` / decide|多个 `LOOKUP`|参会人和时长为 copied，来自 input。开始和结束为 computed，来自 `LOOKUP.busy` 与 input|
|`BookingAgent`|`BOOK_MEETING` / propose|`SCHEDULE`|四个字段均为 copied|
|`Calendar`|`EXEC_BOOK` / execute|对应申请|参数为 copied，`executionId` 为 generated|

Rust 编排智能体负责解析原文，只支持固定句式，遇到其他写法会返回明确错误，不生成声明。业务端把用户的选项拼成这种句式，模拟表现单独放进授权确认，不写进原话。

`transport.rs` 的地址表只供模拟智能体互相访问，因此保留业务名称。

### 8.2 页面怎样呈现

- 新建任务页可以选两个演示场景。选择只影响示例原文和 `fixture`，不会发送场景标识。
- 确认页展示原文和入口的理解，列出打算调用谁和建议授权，并附上各智能体的自报信息。
- 调用图按登记的动作类型绘制。遇到未知智能体或动作时显示原始名称，不能报错。
- 首页示例和规则教学用本地案例解释业务选择。实际订单和追溯台只列出签名证据和核验结论，不计算最低价或可行时段，见 [ADR 0070](../adr/0070-evidence-only-workspace.md)。
- 界面把平台签发的结论称为“调用链追溯结论”，说明写作“评估时通过了证据和授权核验”，不得写成“结果正确”。

### 8.3 场景的预期结果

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

加粗的几行证据完整且未越权，业务选择有问题也照常签发可信结论。

## 9. 实现约束

- 先验原始字节的签名，再解析。等待网络时不持有事务、行锁或连接。
- 平台不得用自描述中的内容发起网络请求。
- 自描述、声明和外部文本都是不可信输入，用户原文也一样。界面按纯文本显示。
- 每种消息都有 Java 与 Rust 共用的签名样例。检查命令见[测试策略](../testing/TEST_STRATEGY.md)。
