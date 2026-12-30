# 业务端与追溯台

|应用|职责|持有|
|---|---|---|
|证据平台（Java）|收集、核验和签名证据，反向追溯|平台私钥、数据库、公钥目录、查询令牌文件|
|业务端（Bun）|让用户提交需求、确认授权、查看结果|业务端私钥、自己的查询令牌|
|追溯台（Bun）|从执行点查看调用链|自己的查询令牌，没有任何私钥|

![三个应用的架构](applications.svg)

浏览器只访问两个独立站点。平台能证明业务端签过某个操作，无法确认谁点击了按钮。拆分理由见 [0061](../adr/0061-app-split.md) 和 [0062](../adr/0062-two-sites.md)。

## 两个网站的分工

- 业务端 `/` 展示教学样例，`/app` 提交需求，`/:id` 查看订单。旧场景链接仍可预填。
- 追溯台按申请或回执查证，确认操作返回业务端。旧入口 `/trace`、`/workbench` 和 `/agents` 仍可访问。
- 任一站点核验失败或平台不可用时，清除旧结论并提示原因。

## 代码与进程

`apps/business` 和 `apps/trace` 各有 Hono 服务和页面。开发时由 Vite 转发，生产各自提供构建产物。两者不能互相引用。`apps/shared` 只放通用组件、报告类型和只读客户端。Zod 校验浏览器输入，报告按平台 JSON 原样读取。

客户端签名仅在业务端调用 `node:crypto`，与 Java 共享[字节样例](../../apps/shared/vector.json)。

本机端口从 `AGENT_TRUST_BASE_PORT` 推算，默认是 19093，上限 65517。平台的采集端口是基数加 9，查询端口加 17，追溯台服务加 18，编排智能体加 8。

## 业务端身份

管理员在 `agenttrust.client.dir` 下登记唯一客户端 `BusinessApp`。用户标识未按客户端隔离，多客户端可能相互冒认。

```text
client/
  BusinessApp/
    keys/<sha256>.pub       可签新消息
    retired/<sha256>.pub    只用于复验旧消息
```

`ClientKeys` 单独加载公钥，拒绝与平台或智能体重合。跨身份签名返回 403 `IDENTITY`。追溯台无签名身份。

## 签名消息

信封沿用 `{payload, keyId, signature}`，签名内容是 `AgentTrust/<kind>/v1\n` 加原始 payload。平台先验签，再解析，遇到未知字段就拒绝。

|字段|要求|
|---|---|
|`clientVersion`|固定为 1|
|`messageId`|非零 UUID，每次用户操作生成一个|
|`subject`|64 位小写十六进制，等于 `Canonical.hash("owner", cookie)`|
|`issuedAt`|毫秒时间戳。首次接收时与平台时钟相差不超过 60 秒|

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

1. 同一事务先按 `messageId` 取咨询锁，再锁任务。新消息检查 `issuedAt` 和业务条件后写入。
2. 已有编号先复验原任务。字节相同则返回原响应，不再检查时间。字节不同返回 409 `CONFLICT`。
3. 重复确认同一声明返回已有凭证，不新增消息或事件。业务端超时只重发一次原字节。

## 存储与复验

`client_messages` 每份原件关联一个事件。事件 `input` 的 `clientId`、`clientKind`、`clientMessageId` 与 `clientMessageDigest` 单独入链，避免与智能体消息混用。

1. 事件记录的摘要必须能找到对应原件，且编号、kind 和任务一致。
2. 用在用或停用的公钥验签，签名身份等于 `clientId`。
3. `subject` 等于任务所有者。
4. 消息内容等于事件记录。`ROOT` 和 `REQUEST` 核对原文与入口，`AUTHORIZE` 核对声明版本和凭证，`RECONFIRM` 核对申请编号和摘要，`REVOKE` 核对授权版本。
5. 任务中一旦出现带客户端签名的事件，之后的用户事件都必须带签名。

自动替代授权时，平台先写 `REVOKE`，其 `supersededBy` 必须等于紧随其后的 `AUTHORIZE` 确认消息摘要。这种撤销没有单独的客户端签名。拆分前的事件不补签，报告按 [userAction](../protocol/TRACE_REPORT.md#用户操作的证据强度) 标明依据。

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

422 表示核验失败，能定位时附事件号和 ID。503 表示核验未完成，执行方拿不到结论就不能执行。见 [ADR 0066](../adr/0066-verification-errors.md)。

## 从业务端打开追溯台

1. 浏览器打开业务端 `GET /api/handoff`，业务端从会话计算只读摘要。表单自动提交，禁用脚本时可手动提交。
2. 追溯台仅允许 `POST /trace-api/session` 建立会话。核对精确业务来源、唯一字段和摘要，正文限 512 字节。写入查看 Cookie 后以 303 跳转。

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
