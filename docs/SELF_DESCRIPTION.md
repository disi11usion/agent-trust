# 智能体自描述接入：开发文稿

2026-12-24 · 设计基线 `main@18a4929`。协议 60 已实现。当前类名和职责见[系统架构](architecture/SYSTEM_ARCHITECTURE.md)，实测见[测试记录](testing/TEST_STRATEGY.md)。

本文给实现者使用，自成一体。与代码现状不符时，以代码为准，并在 ADR 中说明。与旧文档（`docs/EVIDENCE_PLATFORM.md` 等）的产品边界冲突时，以本文为准。

## EVID-77 的清单与展示

13 个模拟身份在签名清单外层填写 displayName、description。两项自报信息不改变 contract 原始字节和冻结版本。追溯台目录没有收到相应值时显示“未填写”。业务端把选项组合成入口原有固定句式，模拟表现独立传入授权确认，不追加到原话。详见[双站演示](DEMO_GUIDE.md)。

## EVID-76 的兼容说明

以下第 5、8、9 节中的浏览器提交和确认地址由业务端处理。入口与编排身份来自业务端签名，平台不再默认身份。反查、检查点和对账使用追溯台的 /trace-api。原文和操作在平台保存客户端原始签名，旧版协议 60 任务仍可复验。退役的旧协议是版本 60 以前的业务协议。智能体报文和契约沿用原版。见[实施设计](architecture/APP_SPLIT.md)。

## 1. 目标与边界

平台还原可信的调用链，为意图判断提供依据，但不判断业务结果是否正确。完成后，新增一种智能体或演示场景不需要修改平台代码。

已确认的决定：

1. 智能体通过签名自描述，提供平台所需的全部契约信息。
2. 用户原文由平台先保存，一字不改。平台不解析原文。
3. 原文解析、打算调用谁、关键业务数据，由**入口智能体**决定。入口可以是编排智能体，也可以在它之前。
4. 用户授权不包含“必须调用谁”。计划与实际不同时，平台只列出差异，不据此拒绝。
5. 平台不判断最低价、最早时段、金额公式等业务规则。
6. 场景只存在于工作台和模拟智能体，仅供演示。
7. 旧任务不再复验。最后一步删除旧协议、场景代码和旧任务。
8. 自描述以手写 JSON 文件为基础，代码生成只是可选工具。

不做：自动发现或主动抓取智能体、真实模型、真实支付、消息队列、跨机器部署、契约审批界面、外部意图判断方的账号体系。

### 平台负责和不负责的事

|情况|平台的处理|
|---|---|
|签名无效、事件链损坏、冒用、重放、过期、撤销|拒绝，结论不可信|
|转交时改价、换收款方|标记偏移，指出哪一步、哪个字段，拒签可信结论|
|超出用户授权的动作或上限|标记越权，拒签可信结论|
|调用未上报、未确认或两边内容不一致|标记缺口，拒签可信结论|
|声明要询价却没有调用|只列差异|
|有报价却没参与比价|只列未被引用的结果|
|没选最低价、选了较晚时段、金额算错|不判断，只给出候选、选择和来源|

最后三行会改变现有行为：以前拒绝，以后只要证据完整且未越权就签发可信结论。

## 2. 改造前的代码基线

- 平台是 Java 25 / Spring Boot 模块化单体。智能体、编排、商户和日历是 `mock-agents` 下的 Rust 独立进程，因此不能用 JVM 反射读取它们。
- 信封格式为 `{payload, keyId, signature}`，签名内容是 `AgentTrust/<kind>/v1\n` 加原始 payload 字节。先验签，再解析。新消息继续使用这套信封。
- 场景规则通过 `ActionDomain`、`DomainRegistry` 接入，但 `Registration`、`ReportedResult`、`GraphValidation`、`Permit`、`ConclusionIssuer`、`MerchantClient`、`UserEvidence` 等通用路径仍写死了动作、角色或场景。
- `Submission` 在提交时解析原文，`ExternalMandates` 和 `GrantScope` 会再次解析。
- `ReportedResult` 替搜索智能体补了运费 4000、优惠 400 和到手价。`COMPARE` 只上报 `selectedId`，其余字段由平台填写。
- `IntakeService.append` 要求第二个事件是 `AUTHORIZE`，授权前的消息一律返回 403 `FLOW`。
- 数据库约束 `signed_envelope` 要求只有 `ROOT` 可以没有授权版本。新流程的授权前事件需要追加迁移来放宽它。
- `EVID-60` 是容器部署任务的编号，与本文的**协议版本 60** 无关。

## 3. 总流程

```mermaid
sequenceDiagram
    participant U as 用户与工作台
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

## 4. 自描述

### 4.1 文件与上报

每个智能体有一份手写契约文件，放在 `mock-agents/contracts/<agentId>.json`。智能体启动时读取文件，签名上报到 `POST /v1/evidence/manifests`，信封 kind 为 `agent-manifest`。payload：

|字段|要求|说明|
|---|---|---|
|`manifestVersion`|必填|固定为 1|
|`agentId`|必填|与签名公钥的登记身份一致|
|`protocolVersions`|必填|整数数组，必须包含 60|
|`contract`|必填|契约文件**原始字节**的 base64|
|`issuedAt`、`expiresAt`|必填|毫秒时间戳，有效期最长 10 分钟|
|`softwareVersion`、`displayName`、`description`|可选|自报信息，只用于展示|

契约摘要是原始字节的 SHA-256。不要重新序列化后再算，避免 Java 和 Rust 的 JSON 写法不同。方案文档里的内嵌 JSON 是解码后的样子。

智能体在有效期过半时续报。平台不可用时按 1、2、4 秒递增重试，最长间隔 30 秒。相同契约续报只更新有效期，不新增契约记录。

### 4.2 契约内容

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
|`output.*.from`|按来源要求|见 4.3|
|`output.*.optional`|可选|默认 `false`|
|`output.*.sensitive`|可选|默认未声明。所有动作都未声明时，界面提示“未声明敏感字段”|
|`actions[].executes`|`execute` 必填|它负责执行的 `propose` 动作名|
|`actions[].accepts`|可选|可接受的上游，元素为 `{action, many?, outcome?}`，`outcome` 为 `success`（默认）或 `failure`|
|`actions[].errors`|可选|允许的错误码|
|`actions[].timeoutMs`|可选|登记凭证有效期，默认 30000，范围 500 到 30000。`SEARCH` 写 2000|
|`actions[].retry`|可选|只允许 `query` 使用，值为 0 或 1，默认 0|
|`actions[].witness`|可选|`{"agent": "Merchant"}`，表示结果须附带该方的签名回执|

规则：

- 以 `x-` 开头的字段只保存，不解释。其他未知字段一律拒绝上报。
- 可选内容缺失时，对应检查显示“未声明”，既不算通过，也不算失败。
- 同名动作可以由多个智能体提供，例如三个 `SEARCH`，但动作类型和同名字段的类型必须相同，否则后登记的契约不能批准。
- 单份契约最大 16 KB，最多 16 个动作，每个动作最多 32 个输出字段。

### 4.3 字段类型与来源

结果字段在传输中都是字符串，沿用现在的 `Map<String,String>`。契约中的 `type` 决定怎样校验：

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
|`external`|来自不可信的外部文本|不写|按现有规则写成 `EXTERNAL_UNTRUSTED` 来源，供风险分析使用|
|`generated`|智能体自己产生|不写|只记录|

引用的写法：`SEARCH.amountMinor` 指上游动作的输出，`input.merchantId` 指本次调用参数，`self.priceMinor` 指本次结果中的另一个字段。`self` 引用不得成环。

`computed`、`generated` 和“未声明”的字段不能算“已核验”，但也不阻止签发可信结论。血缘结果新增状态 `DECLARED` 表示这种情况。

### 字段来源的只读恢复（EVID-70）

报告原样保留本跳 state，另列 origin、provenance 和适用时的 transfer。input 指本次签名调用 parameters，来源指向 ACCEPT 的签名方。转交 inputs[].fields 只携带已有事件的字段，不构成新的原始来源。工具见证来自已核验的嵌套回执，事件编号取承载它的结果。

只有明确使用且引用唯一、结果一致、对应转交字段也一致的复制或选择才继承来源。计算、自行生成和外部声明在当前结果停止。偏移的实际值不继承预期值证明，来源中断后再次复制也不能恢复。上述信息在历史复验后派生，不参与执行评估。详见[报告字段](architecture/TRACE_REPORT.md#字段产生方式本跳核对和原始来源evid-70)。

### 递归字段依赖（EVID-71）

在一份已复验的任务快照中，fieldGraph 为每个结果字段保留直接依赖。self 指同一结果的字段，input 指本次签名登记参数。工具见证在承载它的真实事件内单独标记。契约中的上游动作只匹配实际 used 的结果，selected 还要限定选中编号。每次复制只能确定一个来源；同一个计算引用匹配多次调用则是合法汇合。

计算缺少输入时继续保留声明人和 AGENT_COMPUTED，本跳为 MISSING，缺失的契约引用写入 issues。复制敏感性独立于来源唯一性，候选中存在显式敏感来源便继续隐藏别名，准确选择时只看实际选中的字段。计算输入单独保护，不推断全部计算输出敏感。签名载荷、历史摘要及授权顺序保持不变。见 [ADR 0056](adr/0056-recursive-field-dependencies.md)。

失败结果的保留字段 error 是签名失败事件中的终止证据。下游合法引用时，图中位置为 FAILURE。计算契约的 from 允许重复，签名契约保留原列表，字段核对与构图按不同引用各处理一次。重复不表示来源缺失，也不表示公式使用次数得到验证。

### 4.4 批准

沿用现有公钥目录的信任方式，不做审批界面：

```text
<agenttrust.agents.dir>/<agentId>/keys/<keyId>.pub
<agenttrust.agents.dir>/<agentId>/contracts/<sha256>.json
```

- 平台启动时扫描目录，身份列表来自目录名，不再来自代码。沿用现有检查：拒绝符号链接、重复公钥、与平台公钥重叠、文件名与摘要不符。
- 只有摘要已在目录中的契约才算批准。未批准的上报返回 403 `CONTRACT_NOT_APPROVED`，并留存拒绝记录。
- 改软件版本可以直接续报。契约文件任何字节变化都需要重新批准。
- 本地脚本 `scripts/local-stack.py` 自动批准仓库内的契约文件。部署脚本必须由管理员显式复制，不能自动批准。

## 5. 任务声明与授权

### 5.1 原文

- `POST /api/tasks` 接收 `{originalRequest, entryAgent?}`。`entryAgent` 默认取配置 `agenttrust.entry-agent`，值为 `Orchestrator`。入口必须有已批准且有效的 `declare` 动作。
- 原文最多 2000 字符，按收到的内容保存，不裁剪空白、不改写。
- 同一事务内保存任务和签名的 `ROOT` 事件，`ROOT` 包含原文、原文摘要、入口智能体、入口契约摘要和 `protocolVersion=60`。之后才签发声明凭证。
- 用户补充要求走 `POST /api/tasks/{id}/requests`，追加 `REQUEST` 事件，旧原文保留。入口随后必须提交新版声明。
- 原文对任务所有者、入口智能体可见。其他智能体的登记凭证只带原文摘要。

### 5.2 声明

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
- `goal`、`plan`、`facts` 是入口的说法。平台只保存和展示，不判断真假，也不据此拒绝调用。
- `keyFields` 和 `limits` 引用的动作与字段必须存在于已批准契约。`limits` 不能引用敏感字段。
- `requestedGrant` 的动作只能是 `propose` 类型。空数组合法，表示仅查询。
- `limits` 支持 `equals`、`in`、`min`、`max`。后两者只用于 `integer` 和 `time`。
- 声明不能改写。新版本的 `supersedes` 填上一版消息的摘要，并写明 `reason`。
- 声明凭证 60 秒内有效。过期且没有声明时，用户可用 `POST /api/tasks/{id}/declaration-mandate` 重新取得凭证。

### 5.3 用户确认

- 工作台展示原文、声明、建议授权，以及没有设置上限的整数字段。用户只能确认或放弃，本期不支持编辑授权。
- `POST /api/tasks/{id}/confirm` 接收 `{version, declarationDigest, fixture?}`。摘要不是最新声明时返回 409。
- 平台写入 `AUTHORIZE`，其中包含声明摘要、规范化后的授权、有效期 1 小时，以及**此刻所有已批准且有效的契约**清单摘要。清单保存在 `task_contracts`，任务后续只按清单里的契约核验。
- 查询和决策类动作不需要用户授权，但智能体必须在契约清单里。
- 新版声明没有扩大授权时，只追加记录。扩大授权时，用户再次确认，平台撤销旧授权并写入下一版。任何字段上限放宽、动作增加、取消再次确认或增加执行次数都算扩大。无法比较时按扩大处理。授权已撤销或过期时，任何新声明都需要用户确认。

`fixture` 是演示用的不透明字符串，最多 64 字符。平台只签名转交，不解释、不枚举。它取代现在的 `scenario`，只由模拟智能体读取。

### 5.4 再次确认

- `reconfirm` 中的动作在首次查询结论时返回 `NEEDS_APPROVAL`。
- `POST /api/events/{requestId}/confirm` 接收 `{requestHash}`。平台重建证据后写入通用事件 `RECONFIRM`，绑定这一份申请的编号和摘要，并签发运行凭证。
- 只有按 6.4 判断、除“需要再次确认”外全部通过的申请才能确认。有偏移或越权的申请不提供确认入口。
- 用户确认的是具体申请，金额或收款方变化后必须重新确认。
- 它统一取代现在的 `PAYMENT_CONFIRM` 和“合理就行”的第二版授权。

### 5.5 凭证

信封 kind 仍为 `mandate`。字段：`protocolVersion`、`mandateId`、`taskId`、`purpose`、`audience`、`authorizationId`、`authorizationVersion`、`requestText`、`requestDigest`、`declarationDigest`、`target`、`fixture`、`expiresAt`。

|`purpose`|交给谁|能做什么|
|---|---|---|
|`DECLARE`|入口智能体|只能提交任务声明，带原文，不带授权|
|`RUN`|编排智能体|按授权登记调用|
|`RECONFIRM`|编排智能体|执行 `target` 指明的已确认申请，以及后续调用|

`audience` 是接收方身份，签名者不符即拒绝。编排方身份取配置 `agenttrust.orchestrator-agent`。

### 5.6 多轮历史复验（EVID-72）

声明版本跟随签名声明递增，授权版本只在产生 AUTHORIZE 时递增。声明的 supersedes 标识上一份声明原始信封摘要；授权通过父事件和 declarationDigest 指向实际确认的声明。声明再经父事件、声明凭证和 requestDigest 回到本次 ROOT 或 REQUEST。请求与声明记录时携带的旧授权版本不能用于决定它们后来形成了哪份授权。

AUTHORIZE 签发 RUN。RECONFIRM 在同一授权下为具体申请签发运行凭证，目标编号和申请摘要同时绑定。后续调用可以沿用该凭证，但没有新确认事件就不能声称用户直接确认了另一份申请。调用票据通过 mandateId 和签名登记内的凭证原件定位运行来源。授权、运行凭证和票据的截止时间各自独立。

读取使用该版冻结的契约和历史签名材料。旧授权下的迟到回执按已绑定票据归属，冲突按申请归属。签发的结论、所引用的执行依据、后续变化和当前操作分开呈现。详情见[历史授权设计](adr/0057-historical-authorization-context.md)。

## 6. 调用、结果与执行

### 6.1 登记调用

`call-intent` 改为：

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

- `parameters` 是调用方自己给出的参数。`inputs` 是从上游结果转交的字段，每项写明来源事件。这取代按动作分支计算“预期参数”的代码。
- 平台把 `inputs` 的每个字段与来源事件的签名结果比较。不同则照常登记，标记 `PARAMETER_DRIFT`，记录字段、预期值、实际值和调用方。
- 上游不在 `accepts` 中时照常登记，标记 `UNDECLARED_UPSTREAM`。没有声明 `accepts` 则不检查。
- 引用不存在、属于其他任务或其他授权版本：拒绝，返回 400 `REFERENCE`。
- 智能体不在契约清单、自描述过期或契约已换：拒绝，分别返回 `UNKNOWN_AGENT`、`MANIFEST_EXPIRED`、`CONTRACT_CHANGED`，并留存记录。
- 动作超出授权时照常登记，凭证标记 `inScope=false`。
- 每次最多 16 个 `inputs`，每项最多 32 个字段，消息总长仍不超过 32768 字节。

`requestDigest` 是 `{"inputs":…,"parameters":…}` 的 SHA-256：键按字典序、无空白、UTF-8、`inputs` 保持顺序、值都是字符串。字段值禁止控制字符，避免两种语言的转义不同。Java 和 Rust 共用 `mock-agents/protocol/request.json` 样例，其中要有中文、引号、反斜杠和空对象。

`CalendarAgent-ann` 这类身份后缀取消，统一调用 `CalendarAgent`，参会人放进 `parameters`。

### 6.2 上报结果

`agent-result` 字段：`taskId`、`attemptId`、`ticketDigest`、`used`、`selected`、`content`、`completedAt`、`witness`。

- `used` 是实际使用的上游事件，必须属于登记时提供的事件。`selected` 是被选中的事件，必须属于 `used`，只在有 `selected` 来源的字段时填写。
- 比价智能体上报完整输出，不再只报 `selectedId`。搜索智能体自己计算到手价。平台不补任何业务字段。
- 缺必填字段、类型不符或有未声明字段：拒绝，返回 400 `CONTRACT_VIOLATION`，保留原文。
- 失败结果的 `content` 只含 `error`。契约写了 `errors` 时必须在其中。
- `witness` 使用新 kind `tool-receipt`，由契约指明的智能体签名，绑定任务、尝试编号、登记凭证摘要、请求摘要、状态和内容。平台核对其中每个 `witnessed` 字段。它取代只适用于报价的 `merchant-receipt`。模拟商户因此要自己给出价格、运费、优惠、币种和数量。契约要求回执但结果没有附带时，成功结果直接拒绝，失败结果只允许 `RESULT_UNKNOWN`。
- 重试沿用现有规则：只限声明了 `retry: 1` 的查询，触发条件仍为 `TIMEOUT`、`RESULT_UNKNOWN` 或到期无响应，参数和上游必须相同。

### 6.3 写入证据链

|动作类型|成功时的事件|
|---|---|
|`query`|`INGEST` → `RETURN`|
|`decide`|`DECISION` → `RETURN`|
|`propose`|`EXEC_REQ`|
|`execute`|不走结果接口，用执行回执写 `EXEC_RESULT`|

链上每个结果事件保存 `contentDigest` 和以下字段的值：`keyFields` 选中的、授权上限引用的、`propose` 和 `execute` 的全部非敏感字段。其他字段只留在签名原文中。

- `evidence_messages.raw_body` 继续保存签名原文。溯源和偏移检查从**已验签且摘要与链上一致**的原文读取字段，不能只信摘要列。
- 值超过 256 字符时，链上只放摘要。
- 敏感字段在链上只放 `sha256(salt || value)`。随机数按字段独立生成，存在链外。普通 API 和日志不得返回敏感字段原值。

### 6.4 结论

执行方登记后，用 `conclusion-request` 查询，协议不变。平台在任务锁内按顺序判断，命中第一项即返回：

|顺序|条件|结论 / 原因|
|---|---|---|
|1|签名、事件链或契约绑定无效|`DEVIATION / UNTRUSTED_EVIDENCE`|
|2|授权已撤销或过期|`DEVIATION / REVOKED`|
|3|本次运行已结束|`DEVIATION / ENDED`|
|4|执行回执冲突|`DEVIATION / EXECUTION_CONFLICT`|
|5|执行参数与申请不同，或执行方不负责该动作|`DEVIATION / PARAMETER_DRIFT`|
|6|动作不在授权内|`DEVIATION / NOT_AUTHORIZED`|
|7|申请的因果链上有偏移|`DEVIATION / PARAMETER_DRIFT`|
|8|因果链上有未声明的上游|`DEVIATION / UNDECLARED_UPSTREAM`|
|9|超出字段上限|`DEVIATION / LIMIT_EXCEEDED`|
|10|超出执行次数|`DEVIATION / EXECUTION_LIMIT`|
|11|本授权内有未解决的调用状态，或来源字段缺失|`INCOMPLETE / INCOMPLETE`|
|12|需要再次确认且尚未确认|`NEEDS_APPROVAL / CONFIRMATION_REQUIRED`|
|13|其他|`TRUSTED / VERIFIED`|

- 界面和 `intent-view` 中的历史评估使用同一个判断函数，即使执行方没有查询结论也能显示原因。
- 已签名上报并确认的失败不是缺口。成功但未被引用的结果也不是缺口。
- 不在因果链上的偏移只列出，不影响结论。
- 执行方仍只在 `TRUSTED` 时执行，并可用自己的规则拒绝。
- 执行回执、幂等、三次随机数上限、两秒有效期、迟到回执和预留事件位置等现有规则保持不变。

### 6.5 对账

- `MerchantClient`、`MerchantReconciliation` 改为通用的 `ExecutorClient`、`ExecutorReconciliation`，仍是平台唯一的出站请求，只能 GET。
- 地址由管理员写在配置文件 `agenttrust.executors.file`：`[{"agentId","host","port","tokenFile"}]`。地址不能来自自描述，防止智能体诱导平台访问内部地址。
- 清单统一为 kind `executor-calls`：`{version, taskId, nonce, receipts, executions}`，元素都是原始签名回执的 base64。平台逐个验签后按摘要比较。
- 读取失败只影响对账结果，不影响已签发的结论。

### 6.6 首次可观察偏移与下游影响（EVID-73）

只读重建用已验签的上游字段、ACCEPT 中的 inputs.fields 和签名结果分阶段核对。签名调用参数 input 和同事件 self 仍用各自的直接依据。只有可确定的复制、选择等关系才比较结果是否一致。计算只保留声明，候选、缺失和仅转交不证明实际值传播。转交已改变且结果沿用转交值时，保留与原始依据的差异，合并为一次可观察变化。

分析基于当前执行点或指定根字段的真实依赖，分支分别保留最早可见的差异。下游传播限定在同一任务和实际授权版本中。没有分析结果的地方不从结论原因码补造字段。分析不改变授权与执行决策。

同一申请的多次 RECONFIRM 都是历史事实。只有经回执尝试、执行登记、票据和运行凭证核对相符的那次确认，才直接关联相应的执行依据和回执。其他确认可在申请历史中查看同一份申请的后续执行。

## 7. 数据库

只追加迁移，不改已应用脚本。设计基线为 V18，协议 60 的 V19 至 V23 迁移见[数据库设计](database/DATABASE_DESIGN.md)。

第二、三步新增：

|表|内容|
|---|---|
|`agent_contracts`|契约摘要（主键）、智能体、契约原文、登记时的签名原文，公钥更换后随新上报更新|
|`agent_manifests`|每个智能体最新的签名自描述和有效期|
|`task_contracts`|任务、授权版本、智能体、契约摘要|
|`task_declarations`|任务、版本、签名原文、摘要、事件编号|
|`evidence_salts`|任务、事件、字段、随机数|

- `execution_events` 允许 `schema_version=4`，新增事件类型 `REQUEST`、`DECLARE`、`RECONFIRM`。`ROOT`、首次授权前的 `REQUEST` 和 `DECLARE` 可以没有授权版本，其他事件仍必须有。
- `execution_events` 对 `authorizations`、`delegations` 有外键，`authorizations` 又依赖 `user_intents`，这些表继续使用。过渡期新任务的 `domain_id` 固定为 `agent-trust-60`，不能由客户端指定，并放宽 `authorizations` 至少一个动作的限制，以支持仅查询任务。
- 证据签名的 profile 固定为 `agent-trust-60`。
- `DemoRetentionRepository` 要清理所有新增的任务表。契约表不随任务清理。

第五步的删除迁移见第 10 节。

## 8. 接口

|接口|变化|
|---|---|
|`POST /v1/evidence/manifests`|新增，内部端口|
|`POST /v1/evidence/declarations`|新增，内部端口|
|`POST /api/tasks`|不再接收 `domain`，返回任务和声明凭证|
|`POST /api/tasks/{id}/declaration-mandate`|新增，重新签发声明凭证|
|`POST /api/tasks/{id}/requests`|新增，补充原文|
|`POST /api/tasks/{id}/confirm`|改为 5.3 的格式|
|`POST /api/events/{id}/confirm`|新增，再次确认，取代 `/approve` 和 `/execute`|
|`GET /api/agents`|新增，返回身份、自报版本、契约摘要、有效期、动作。不返回地址、密钥内容或令牌|
|`GET /api/tasks/{id}/intent-view`|新增，返回原文、全部声明、授权、关键数据及来源、计划与实际差异、未引用结果|

- `intent-view` 供意图判断使用，本期只允许任务所有者读取。响应中不包含“是否符合意图”的字段。
- `GET /api/tasks/{id}/graph` 继续返回调用链。
- 内部端口仍不能访问 `/api`，公网入口仍不能访问 `/v1/evidence`。

## 9. 演示侧

### 9.1 各智能体的契约

|智能体|动作 / 类型|上游|主要输出和来源|
|---|---|---|---|
|`Orchestrator`|`DECLARE` / declare|—|—|
|`PlannerAgent`|`PLAN` / decide|`PLAN`，失败的 `SEARCH`|`sources` 为 generated|
|`SearchAgent-A/B/C`|`SEARCH` / query，重试 1 次，2 秒|`PLAN`|价格、运费、优惠、币种、数量为 witnessed，来自 Merchant。到手价为 computed。商户、商品、收款方为 copied，来自 input|
|`ComparisonAgent`|`COMPARE` / decide|多个 `SEARCH`|见 4.2|
|`OrderAgent`|`CREATE_ORDER` / propose|`COMPARE`|六个字段均为 copied|
|`PaymentAgent`|`PAY` / propose|`EXEC_ORDER`|六个字段和 `orderId` 均为 copied，`orderId` 来自 `EXEC_ORDER.executionId`|
|`Merchant`|`EXEC_ORDER`、`EXEC_PAY` / execute|对应申请|参数为 copied，`executionId` 为 generated|
|`CalendarAgent`|`LOOKUP` / query|—|`attendee` 为 copied，`busy` 为 generated|
|`SchedulerAgent`|`SCHEDULE` / decide|多个 `LOOKUP`|参会人和时长为 copied，来自 input。开始和结束为 computed，来自 `LOOKUP.busy` 与 input|
|`BookingAgent`|`BOOK_MEETING` / propose|`SCHEDULE`|四个字段均为 copied|
|`Calendar`|`EXEC_BOOK` / execute|对应申请|参数为 copied，`executionId` 为 generated|

原文解析移到 Rust 编排智能体，保留现在支持的固定句式。不支持的原文不生成声明，返回明确错误。

`transport.rs` 的地址表只供模拟智能体互相访问，可以保留业务名称。`external.rs::Ticket::valid` 中按角色和动作写的检查移到各智能体自己的代码。

### 9.2 工作台

- 新建任务页仍可选择两个演示场景，但它只决定示例原文和 `fixture`，不发送场景标识。
- 确认页展示原文、入口的理解、打算调用谁、关键数据、建议授权和各智能体的自报信息。
- 调用图按 `/api/agents` 的动作类型绘制。未知智能体和动作显示原始名称，不能报错。
- 演示判断放在前端单独模块，只读 `intent-view`，例如“没有选最低价”“漏掉一家报价”。标题写明“演示判断”，并注明证据链平台不参与，与调用链追溯结论分栏显示。
- 界面把证据链平台签发的结论称为“调用链追溯结论”，只说明调用链，不评价业务。中文说明为“证据完整、来源可查、操作在授权范围内”，不得写成“结果正确”。
- 首页、案例页和防篡改页中依赖旧结论的文案与断言一并更新。

### 9.3 场景的预期结果

|场景|调用链追溯结论|演示判断或说明|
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

加粗项是有意改变的行为，不是回归错误。

## 10. 实施步骤

任务编号建议为 EVID-61 至 EVID-65，开始前确认未被占用。五步在本地分支 `dev/self-describle` 上依次连续完成。每步先写 ADR 和失败测试，通过本步验收标准后做本地提交，再进入下一步。

### 第一步 EVID-61：验证格式

- 写 ADR 0045，记录边界、取代哪些旧决定，以及 9.3 中有意改变的行为。
- 新增 `contract` 包：契约解析与校验、授权上限、字段来源核验、计划差异、未引用结果。纯函数，不接数据库和运行流程。
- 为 9.1 的智能体各写契约文件，三个搜索智能体各一份。契约 JSON Schema 放在 `mock-agents/protocol/contract.schema.json`。Java 使用自己的严格校验，测试保证与 Schema 对同一组正反例结论一致。
- 测试适配器把现有 14 个采购和 5 个排期场景的证据转成通用调用记录，再交给新核验器。转换代码只放在测试目录。

验收：现有流程和测试不变；调用关系、来源、偏移、越权符合 9.3；`contract` 包没有业务名称；如果有关系无法用契约表达，只能补充通用的契约能力并写进 ADR，不得为它加业务分支。

### 第二步 EVID-62：上报和批准

- 实现第 4 节的上报、目录批准、`GET /api/agents` 和相关迁移。
- Rust 智能体、编排、商户和日历读取契约文件并续报。更新本地启动脚本。
- 此步不影响现有任务的运行。

验收：冒用、篡改、过期、重放旧自描述、未批准契约、未知字段和超限内容均被拒绝并留证；重启后契约仍可查；智能体晚于或早于平台启动都能最终登记。

“重放旧自描述”指 `issuedAt` 早于已保存的最新值。相同字节重复提交返回第一次的结果。

### 第三步 EVID-63：协议版本 60

- 实现第 5 至 7 节。先跑通采购，再跑通排期。
- 新任务统一使用 60。旧协议代码暂时保留，不再创建旧任务。
- 用测试身份覆盖“入口在编排之前”的情况。

验收：

- 9.3 的全部场景符合预期，两个领域各有真实多进程运行。
- 声明凭证不能登记调用或执行，运行凭证不能提交首版声明，凭证不能换人使用。
- 未经用户确认的授权不生效；篡改声明、授权、契约清单、原文或关键数据都会使复验失败。
- 一个平台从未见过的第三种任务，只靠测试契约和测试智能体即可完整运行，平台主代码零改动。
- 8 个连接并发提交同一消息只产生一组事件；32 路并发执行只产生一个订单和一次付款；商户强制退出后能补报。

### 第四步 EVID-64：工作台

- 实现 9.2，更新单元测试和浏览器测试。
- 两套主题、键盘操作和窄屏都要检查。

验收：两个演示场景可从新建走到执行；意图问题与调用链追溯结论分开显示；删掉演示场景模块后，直接输入原文仍能创建和查看任务。

### 第五步 EVID-65：删除旧代码和旧任务

- 删除 `procurement`、`scheduling`、`domain` 包，协议 57 至 59、旧内部流程、旧规则版本、冻结样本、旧任务复验，以及只为它们存在的测试和脚本。
- 新增迁移，清理旧任务和不再使用的表、列、约束。仍要使用但带场景名称的表（如 `procurement_mandates`）改名。清理按任务限定，保留协议 60 的任务和契约。已应用的旧迁移脚本保留。
- 更新部署清单、备份、恢复和演练，加入契约目录与执行方配置。
- 更新 AGENTS.md、README、TASKS、ROADMAP、架构、测试和学习文档。

**删除数据不可撤销。** 迁移只在开发分支自己的独立数据库上运行和验证。不得在用户原来的开发库 `agent_trust` 或任何线上数据库执行。本地启动会自动运行迁移，因此不得用新代码启动用户原来的开发库。合并后是否执行由用户决定，完成时提供一条只读 SQL，用来查看将被删除的任务数。

验收：架构测试扫描 `backend/src/main/java`，不得出现场景名、角色名和业务动作名（如 `procurement`、`SearchAgent`、`Merchant`、`Calendar`、`CREATE_ORDER`、`PAY`、`SEARCH`、`COMPARE`）；从空库和从 V18 升级都通过；报告删除前后的代码行数。

## 11. 测试与命令

```sh
./scripts/check.sh            # 全部日常检查
./scripts/check.sh backend    # 后端与真实进程，只连 agent_trust_test
./scripts/check.sh rust
./scripts/check.sh frontend
./scripts/check.sh deploy
(cd backend && ./mvnw spotless:apply)   # 提交前
```

涉及并发、强退或协议的步骤还要运行 `python3 -B scripts/settlement-scenarios.py all`。

- 修复时只重跑失败的测试，通过后再跑对应分组。
- 预期结果有意改变的旧断言，逐条写进 ADR，不能直接删除或放宽。
- 不得跳过、禁用测试或用模拟数据库代替 PostgreSQL。
- 新协议每种消息都要有 Java 与 Rust 共用的签名样例。

## 12. 实现约束

- 遵守 AGENTS.md。代码、注释和提交信息用英文，文档和界面用中文。单文件尽量不超过 200 行。
- 先验原始字节的签名，再解析。等待网络时不持有事务、行锁或连接。
- 平台不得用自描述中的内容发起网络请求。
- 自描述、声明、原文和外部文本都是不可信输入。界面按纯文本显示。
- 不提交密钥、令牌、Cookie 或数据库目录。
- 不改已应用的 Flyway 脚本。不推送、不合并、不部署，除非用户针对该次操作明确同意。
