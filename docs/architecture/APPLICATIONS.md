# 业务端与追溯台

系统分成三个应用，边界按谁持有什么密钥来划：

|应用|职责|持有|
|---|---|---|
|证据平台（Java）|收集、核验和签名证据，反向追溯|平台私钥、数据库、公钥目录、查询令牌文件|
|业务端（Bun）|让用户提交需求、确认授权、查看结果|业务端私钥、自己的查询令牌|
|追溯台（Bun）|从执行点查看调用链|自己的查询令牌，没有任何私钥|

![三个应用的架构](applications.svg)

业务端和追溯台是两个独立网站，浏览器只访问它们，不直接访问平台。平台内部的划分见[系统架构](SYSTEM_ARCHITECTURE.md)，拆分的理由见 [ADR 0061](../adr/0061-app-split.md) 和 [ADR 0062](../adr/0062-two-sites.md)。

## 能证明什么

业务端为用户的每次操作签名，平台保存签名原件。它能证明，持有业务端私钥的一方对某个用户标识和某一版声明提交过这次确认。

它不能证明屏幕前的人真的点了按钮。业务端如果被攻破，可以伪造确认，也可以显示假页面。但它改不了平台里已有的证据，也不能冒充智能体。

## 两个网站的分工

||业务端|追溯台|
|---|---|---|
|给谁用|发起任务的用户|想核对某次执行的人|
|能做什么|提交需求，确认或撤销授权，再次确认付款，查看订单或预约结果|从执行点反查调用链，查看字段来源、偏移和历史授权|
|页面语言|商品、金额和会议时间|事件、签名和依据|
|对平台|签名操作和只读查询|只有只读查询|
|对编排智能体|转交凭证|不能访问|

- 业务端的订单、付款和预约结果各有“查看调用链”，带着执行事件编号打开追溯台。追溯台没有授权和付款按钮，需要确认时链接回业务端。
- 业务端只有采购和会议预约两种流程，教学示例和模拟表现的选项也都在这里。
- 证据核验失败或平台不可用时，业务端必须明确提示，不能显示“成功”。两个应用都不缓存报告，也不在失败时显示上一次结论。

业务端首页 `/` 只展示教学示例，`/app` 提交需求，`/:id` 核对订单。旧地址 `/trace`、`/workbench` 和 `/agents` 仍可使用，三个已发布的场景链接仍会预填选项。

## 代码与进程

```text
backend/        证据平台，单个 Maven 项目
apps/business/  业务端的页面和服务端
apps/trace/     追溯台的页面和服务端
apps/shared/    主题、通用组件、报告类型和平台只读客户端
mock-agents/    模拟智能体与执行方
```

- `business` 和 `trace` 互不引用。签名代码只放在 `business`，不能放进 `shared`。
- 签名格式和用户标识的算法要与平台逐字节一致，Java 和 TypeScript 用同一组样例测试。
- 两个应用原样使用平台返回的 JSON。Zod 只校验浏览器输入，不改写报告。
- 签名用 `node:crypto` 的 Ed25519，没有引入其他密码库。
- `apps` 是一个 Bun workspace，共用一份锁文件。生产环境由各自的 Hono 服务提供构建好的页面，开发时由 Vite 把接口转发过去。

本机端口从 `AGENT_TRUST_BASE_PORT` 推算，默认是 19093，上限 65517。平台的采集端口是基数加 9，查询端口加 17，追溯台服务加 18，编排智能体加 8。

## 业务端身份

管理员把业务端公钥放进 `agenttrust.client.dir`：

```text
client/
  BusinessApp/
    keys/<sha256>.pub       可签新消息
    retired/<sha256>.pub    只用于复验旧消息
```

- 只允许 `BusinessApp` 这一个客户端身份。用户标识没有按客户端区分，允许多个客户端会互相冒认。
- 公钥不能与平台或任何智能体的公钥相同，启动时检查。目录和文件名的检查方式与智能体公钥目录一致。
- `ClientKeys` 单独保存这些公钥，不并入智能体的 `Registry`。智能体私钥签的确认、业务端私钥签的智能体上报，都返回 403 `IDENTITY`。追溯台没有登记，它签的任何消息都无效。

## 签名消息

信封沿用 `{payload, keyId, signature}`，签名内容是 `AgentTrust/<kind>/v1\n` 加原始 payload。平台先验签，再解析，遇到未知字段就拒绝。

每条消息都有以下字段：

|字段|要求|
|---|---|
|`clientVersion`|固定为 1|
|`messageId`|非零 UUID，每次用户操作生成一个|
|`subject`|64 位小写十六进制，等于 `Canonical.hash("owner", cookie)`|
|`issuedAt`|毫秒时间戳。首次接收时与平台时钟相差不超过 60 秒|

不同操作另带各自的字段：

|kind|路径，前缀 `/v1/client`|字段|对应事件|
|---|---|---|---|
|`task-request`|`/requests`|`create`、`taskId`、`originalRequest`、`entryAgent`|`ROOT` 或 `REQUEST`|
|`mandate-renewal`|`/renewals`|`taskId`|`REQUEST`，`renewal=true`|
|`grant-confirmation`|`/grants`|`taskId`、`version`、`declarationDigest`、`runner`、`fixture`|`AUTHORIZE`|
|`execution-confirmation`|`/executions`|`requestId`、`requestHash`|`RECONFIRM`|
|`grant-revocation`|`/revocations`|`taskId`、`version`|`REVOKE`|

- 新任务的 `taskId` 由业务端生成，所以 `ROOT` 的签名原件也绑定任务。`create=true` 而任务已存在时返回 409。
- 补充要求时 `create=false`，`entryAgent` 必须为 null，沿用创建任务时的入口。
- `runner` 是运行凭证的接收方，必须是当前有效登记的智能体。再次确认时沿用原授权凭证的接收方。
- 平台不解释 `fixture`，也不默认任何智能体。入口和编排身份都由业务端配置。

成功时返回 `{taskId, mandate, purpose}`，撤销返回 `{}`。

### 幂等与并发

平台在同一个事务中按以下顺序处理：

1. 按 `messageId` 取事务级咨询锁，再锁任务。所有客户端消息都按这个顺序加锁。
2. `messageId` 已存在时，先复验已存任务。原始字节相同则返回原响应，不检查 `issuedAt`；字节不同则返回 409 `CONFLICT`。
3. `messageId` 不存在时，检查 `issuedAt` 和业务条件，然后写入。

用户重复确认同一份声明时，平台返回已有凭证，不新增事件，也不保存第二条消息。

业务端请求超时后，只能用**同一份字节**重试一次。重新签名会变成一次新操作。

## 存储与复验

`client_messages` 表保存业务端原件，每条对应一个事件，结构见[数据库设计](DATABASE_DESIGN.md)。事件的 `input` 另外记录 `clientId`、`clientKind`、`clientMessageId` 和 `clientMessageDigest`，由平台签名并入链。这些字段与智能体消息的 `messageDigest` 和 `kind` 分开存放，两者混用会影响去重和复验。

复验用户事件时检查：

1. 事件记录的摘要必须能找到对应原件，且编号、kind 和任务一致。
2. 用在用或停用的公钥验签，签名身份等于 `clientId`。
3. `subject` 等于任务所有者。
4. 消息内容等于事件记录。`ROOT` 和 `REQUEST` 核对原文与入口，`AUTHORIZE` 核对声明版本和凭证，`RECONFIRM` 核对申请编号和摘要，`REVOKE` 核对授权版本。
5. 任务中一旦出现带客户端签名的事件，之后的用户事件都必须带签名。

第 5 条有一个例外。用户确认扩大后的授权时，平台会先自动写一条 `REVOKE`，用户没有单独签过它。该事件的 `input` 写有 `supersededBy=<确认消息摘要>`，复验时要求下一条事件就是携带同一摘要的 `AUTHORIZE`。

业务端拆分之前的旧事件没有签名原件，仍按原规则复验，不补签。报告用 `userAction` 说明每次操作的[证据强度](../protocol/TRACE_REPORT.md#用户操作的证据强度)。界面写作“业务端签名确认”和“仅平台记录”，不要写成“用户本人已签名”。

## 只读查询

平台的查询端口只有 `/v1/query` 下的 GET 接口，完整列表见[协议](../protocol/SELF_DESCRIPTION.md#7-存储与接口)。

- 请求带 `Authorization: Bearer <64 位十六进制>`。令牌从文件读取，按恒定时间比较。业务端和追溯台各用一个，可以分别更换。
- 除 `agents` 外都要带 `X-Subject`，即用户标识的摘要。所有者不符时返回 404。
- 令牌泄露后，对方可以按已知标识读取任务，但不能写入。

### 错误

|情况|平台|应用给浏览器|
|---|---|---|
|证据核验失败，包括锚点不匹配或历史回退|422 `UNTRUSTED_EVIDENCE`|422，原样|
|数据库故障或查询超时|503 `DATABASE_UNAVAILABLE` 等|503，原样|
|锚点文件无法读取|503 `ANCHOR_UNAVAILABLE`|503，原样|
|平台连接失败或超时|无|503 `PLATFORM_UNAVAILABLE`|
|应用令牌或密钥配置错误|401，或 403 `IDENTITY`|502，并记日志|

503 只说明核验没有完成，不能据此认为证据已经受损。422 按检查类别说明失败位置，能确定时返回事件号和事件 ID，见 [ADR 0066](../adr/0066-verification-errors.md)。执行方查询遇到 503 时得不到结论，因此不会执行。

## 从业务端打开追溯台

两个网站的 Cookie 互不相通，业务端用一次表单提交把只读身份交给追溯台：

1. 用户点击“查看调用链”，浏览器打开业务端的 `GET /api/handoff`。
2. 业务端从自己的会话计算只读摘要，返回一个自动提交的表单页。禁用脚本时可以手动点击按钮。
3. 浏览器把表单提交到追溯台的 `POST /trace-api/session`。追溯台核对来源和字段，正文不能超过 512 字节，随后写入自己的查看 Cookie 并跳转到对应事件。

|Cookie|应用|路径|
|---|---|---|
|`agent_trust_owner`|业务端|`/api`|
|`agent_trust_viewer`|追溯台|`/trace-api`|

两个 Cookie 都不指定 Domain，启用 HttpOnly 和 SameSite=Strict，线上另加 Secure。交接页的 Referrer-Policy 是 `strict-origin`，并且不允许缓存。摘要只能出现在请求体和查看 Cookie 中，不能写进链接或日志。

没有查看凭据时，追溯台提示用户从业务端进入。智能体目录不需要会话。除了建立会话的 POST，追溯台其他接口只允许 GET。

## 业务端接口

- `/api/tasks`、`/api/events` 和 `/api/agents` 负责提交、确认、撤销和查看任务。请求格式见[任务声明与授权](../protocol/SELF_DESCRIPTION.md#4-任务声明与授权)。反查报告、对账和检查点只在追溯台提供。
- `POST /api/runs` 把凭证的原始字节转交给编排智能体，上限 16384 字节，超时 5 秒。目标地址来自配置，不跟随重定向，只透传已知的响应状态。
- 提交和转交是两步。转交失败时任务已经存在，用户可以看到它并重新转交。

两个应用各有来源检查和限流，线上演示时每个来源地址每分钟最多 60 次请求。

容器怎样部署和联网，见[部署与演练](../deployment/DEPLOYMENT.md)。
