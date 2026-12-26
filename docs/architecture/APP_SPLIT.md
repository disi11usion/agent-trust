# 证据链平台、业务端与追溯台拆分：实施设计

EVID-77 从 `main@0a084ef` 拆出两个根站点。第 7、8 节及 [ADR 0062](../adr/0062-two-sites.md) 记录新的来源和查看会话交接。

EVID-76 · 2026-12-25 · 基线 `main@56fd21a`（含 EVID-75）· 开发分支 `dev/split-platform`。本地实施记录见 [ADR 0061](../adr/0061-app-split.md) 和 [验收矩阵](../testing/TEST_STRATEGY.md)。保留设计基线供对照。

已确认的决定：

1. 拆成三个应用，按信任边界划分，不做微服务：
   - **证据链平台**（Java）：收集、核验、签名和追溯。独占数据库与平台私钥。
   - **业务端**：模拟真实业务，给用户提交需求、确认授权、看结果。持有签名私钥。
   - **追溯台**：查看调用链，由现在的工作台演变而来。没有任何私钥，只能读。
2. 用户操作由业务端签名，平台验签后写入证据。
3. 浏览器只访问业务端和追溯台，不直接访问平台。
4. 业务端和追溯台用 TypeScript，运行时为 Bun，服务端框架为 Hono，输入校验用 Zod。

![三个应用的架构](app-split.svg)

技术选型的边界：

- 页面沿用 React 19、Vite、HeroUI v3、Tailwind v4、TanStack Query、React Router、React Flow。生产环境由各自的 Hono 服务提供构建好的静态文件，开发时由 Vite 把接口转发到 Hono。
- 签名用 `node:crypto` 的 Ed25519，不引入额外密码库，不引入 Next.js、NestJS 或 ORM。
- Zod 只校验浏览器输入，不重写平台报告，也不对报告做删减。
- `apps` 用一个 Bun workspace 和一份锁文件，锁定 Bun 与依赖的具体版本。服务端测试用 `bun test`，页面单测沿用 Vitest，浏览器测试沿用 Playwright。

标有【默认】的是设计者的选择，可以在动手前改。

## 1. 目标

1. 平台独占数据库和平台私钥，不认识浏览器、Cookie 和业务场景。
2. 平台的每一次业务写入都来自一条签名消息。查询接口只读。
3. 用户提交、确认、撤销的签名原件进入证据，可以离线复验。
4. AgentTrust 自描述证据协议（v60）的智能体报文、契约、19 个场景的结论和旧任务的复验都不变。

不做：微服务、消息队列、注册中心、网关框架、跨机器部署、账号体系、应用自己的数据库、报告签名导出、移除 `fixture`。

### 能证明与不能证明

- 能证明：持有业务端私钥的一方，对某个用户标识、某一版声明，提交过这次确认。
- 不能证明：屏幕前的人真的点了按钮。被攻破的业务端可以伪造确认，也可以显示假页面，但改不了平台里已有的证据，也不能冒充智能体。

## 2. 模块与进程

仓库不拆，目录如下：

```text
backend/        证据链平台，仍是单个 Maven 项目
apps/business/  业务端：页面 + 服务端
apps/trace/     追溯台：页面 + 服务端
apps/shared/    主题、通用组件、平台报告类型、平台只读客户端
mock-agents/    不变
```

- `business` 和 `trace` 互不引用。签名代码只放在 `business`，不能放进 `shared`。
- 现有 `frontend` 按页面拆入两个应用，拆完后删除。
- 签名格式和用户标识算法要与平台逐字节一致，用同一组样例在 Java 和 TypeScript 中测试。
- `OwnerCookie`、`DemoGuard`、`HostCaddyConnector` 的职责移出平台。
- `TaskApi` 和 `AgentApi` 的读取改为 QueryApi 和 AgentApi，删除旧 TaskApi。
- `DemoExpiry` 留在平台，因为它删除证据表。
- 两个应用原样使用平台的 JSON 响应，不另建一套报告模型。

|进程|监听|持有|
|---|---|---|
|平台，签名写入|`EvidenceListener`，沿用现端口|平台私钥、数据库、公钥目录|
|平台，只读查询|MVC，新端口|查询令牌文件|
|业务端|HTTP，沿用 `AGENT_TRUST_HTTP_PORT`|业务端私钥、自己的查询令牌|
|追溯台|HTTP，新端口|自己的查询令牌|

本地平台查询端口取 `base+17`，追溯台取 `base+18`，常规栈的 base 上限为 65517。`scripts/trace/field_graph.py` 的专项浏览器移到 `base+19`，`scripts/integration/wire60.py` 的临时端口探测覆盖 21 个端口（两站分别使用 base+19、base+20）。原来的 API 端口指向业务端，反查报告改向追溯台或平台查询接口。

## 3. 业务端身份

平台新增 `agenttrust.client.dir`：

```text
client/
  BusinessApp/
    keys/<sha256>.pub       可签新消息
    retired/<sha256>.pub    只用于复验旧消息
```

- 目录、文件名、符号链接和公钥编码的检查沿用 `Registry`。
- 追溯台不在这个目录中登记，它签的任何消息都无效。
- 只允许一个客户端身份【默认】。用户标识目前没有按客户端区分，多个客户端会互相冒认。
- 公钥不能与平台公钥或任何智能体公钥相同，启动时检查。
- 用独立的 `ClientKeys` 保存，不并入 `Registry`。智能体私钥签的确认、业务端私钥签的智能体上报，都返回 403 `IDENTITY`。
- `retired` 只解决业务端换钥。智能体旧公钥仍能签新消息的问题另行处理。

## 4. 签名消息

信封沿用 `{payload, keyId, signature}`，签名内容仍是 `AgentTrust/<kind>/v1\n` 加原始 payload。先验签，再解析。未知字段拒绝。

全部消息都有以下字段：

|字段|要求|
|---|---|
|`clientVersion`|固定为 1|
|`messageId`|非零 UUID，每次用户操作生成一个|
|`subject`|64 位小写十六进制，等于现有 `Canonical.hash("owner", cookie)`|
|`issuedAt`|毫秒时间戳。首次接收时与平台时钟相差不超过 60 秒|

各消息另有：

|kind|路径，前缀 `/v1/client`|字段|对应事件|
|---|---|---|---|
|`task-request`|`/requests`|`create`、`taskId`、`originalRequest`、`entryAgent`|`ROOT` 或 `REQUEST`|
|`mandate-renewal`|`/renewals`|`taskId`|`REQUEST`，`renewal=true`|
|`grant-confirmation`|`/grants`|`taskId`、`version`、`declarationDigest`、`runner`、`fixture`|`AUTHORIZE`|
|`execution-confirmation`|`/executions`|`requestId`、`requestHash`|`RECONFIRM`|
|`grant-revocation`|`/revocations`|`taskId`、`version`|`REVOKE`|

- 新任务的 `taskId` 由业务端生成，这样 `ROOT` 的签名原件也绑定任务。`create=true` 而任务已存在时返回 409。
- `create=false` 时 `entryAgent` 必须为 null，沿用任务创建时的入口。
- `runner` 取代平台配置 `agenttrust.orchestrator-agent`，必须是当前有效登记的智能体，成为运行凭证的 `audience`。`RECONFIRM` 沿用该授权凭证的 `audience`，不再读配置。
- `agenttrust.entry-agent` 也移到业务端配置。平台不再默认任何智能体。
- `fixture` 保持现有长度限制，平台不解释。

响应沿用现有 `{taskId, mandate, purpose}`，撤销返回 `{}`。

### 幂等与并发

在同一个事务中按以下顺序处理：

1. 按 `messageId` 取事务级 advisory lock，再锁任务。所有客户端消息都按这个顺序。
2. `messageId` 已存在：原始字节相同则返回该事件的原响应，不检查 `issuedAt`。字节不同则 409 `CONFLICT`。
3. `messageId` 不存在：检查 `issuedAt`，再执行现有业务检查并写入。

用户再次确认同一份声明时，沿用现有行为：返回已有凭证，不新增事件。此时第二条消息没有对应事件，不保存。

业务端请求超时后，只能用**同一份字节**重试一次。重新签名会变成新操作。

## 5. 存储与复验

追加迁移 `V24__client_messages.sql`，不修改旧脚本：

```sql
CREATE TABLE client_messages (
    message_id uuid PRIMARY KEY,
    task_id uuid NOT NULL,
    event_id uuid NOT NULL UNIQUE,
    kind text NOT NULL CHECK (kind IN ('task-request','mandate-renewal',
        'grant-confirmation','execution-confirmation','grant-revocation')),
    raw_body bytea NOT NULL CHECK (octet_length(raw_body) BETWEEN 1 AND 32768),
    FOREIGN KEY (task_id, event_id) REFERENCES execution_events (task_id, id) ON DELETE CASCADE
);
CREATE INDEX client_messages_task ON client_messages (task_id, event_id);
```

`ON DELETE CASCADE` 是为了回退：旧版平台的过期清理不认识这张表，没有它就会因外键删不掉新任务。新版的 `DemoRetentionRepository` 仍要显式先删。

事件的 `input` 增加 `clientId`、`clientKind`、`clientMessageId`、`clientMessageDigest`，由平台签名并入链。**不要复用** `messageDigest`、`kind` 或 `Stored.raw`。现有代码用它们判断智能体消息，复用会影响去重和复验，也会让旧版平台无法读新任务。`Stored` 增加单独的客户端消息字段，`history.sql` 增加一个 LEFT JOIN。

`EvidenceJournal.replay` 对用户事件检查：

1. 有 `clientMessageDigest` 当且仅当存在对应原件，且 ID、kind、摘要、任务一致。
2. 用现用或停用公钥验签，签名身份等于 `clientId`。
3. `subject` 等于任务所有者。
4. kind 与事件类型匹配，且内容等于事件记录：
   - `ROOT`、`REQUEST`：原文、入口、续发标记。
   - `AUTHORIZE`：声明版本与摘要，凭证中的 `audience` 和 `fixture`。
   - `RECONFIRM`：申请编号等于父事件，摘要等于申请事件摘要。
   - `REVOKE`：授权版本。
5. 任务中一旦出现带客户端签名的事件，之后的用户事件都必须带签名。

第 5 条有一个例外。确认扩大后的授权时，平台会先自动写一条 `REVOKE`，用户没有单独签过它。该事件的 `input` 写 `supersededBy=<确认消息摘要>`，复验时要求下一条事件就是携带同一摘要的 `AUTHORIZE`。

旧事件没有这些字段，仍按原规则复验，不补签。

### 报告

`authorizationContext` 与 `authorizationHistory` 中，每次授权、再次确认和撤销增加：

```json
{"userAction": {"evidence": "CLIENT_SIGNED", "clientId": "BusinessApp",
  "messageDigest": "…", "issuedAt": 0}}
```

旧事件为 `PLATFORM_RECORDED`，其余字段为 null。自动撤销为 `SUPERSEDED`，指向对应确认。这一项只说明证据强度，不改变结论、缺口或执行资格。界面文案为“业务端签名确认”和“仅平台记录”，不要写成“用户本人已签名”。

## 6. 只读查询

平台 MVC 只保留以下 GET 和健康检查：

```text
/v1/query/tasks
/v1/query/tasks/{id}/view
/v1/query/tasks/{id}/checkpoint
/v1/query/tasks/{id}/reconciliation
/v1/query/events/{id}/trace-report?fieldEvent=&field=
/v1/query/agents
```

- 请求带 `Authorization: Bearer <64 位十六进制>`，令牌从文件读取，恒定时间比较。格式沿用执行方对账令牌。业务端和追溯台各用一个令牌，可以单独更换。
- 除 `agents` 外都要带 `X-Subject`。所有者不符返回 404，与现状一致。
- 令牌泄露后可以按已知标识读取任务，但不能写入。

### 错误

|情况|平台|应用给浏览器|
|---|---|---|
|证据核验失败|422 `UNTRUSTED_EVIDENCE`|422，原样|
|数据库故障|503 `DATABASE_UNAVAILABLE` 等|503|
|锚点文件无法读取|503 `ANCHOR_UNAVAILABLE`|503|
|锚点存在但不匹配或回退|422|422|
|平台连接失败、超时|无|503 `PLATFORM_UNAVAILABLE`|
|应用令牌或密钥配置错误|401 或 403 `IDENTITY`|502，并记日志|

- `EvidenceJournal.verify` 原先把所有 `RuntimeException` 都变成 422。先单独处理 `DataAccessException` 和 `HistoryAnchors` 抛出的 `UncheckedIOException`，再处理其余异常。
- 执行方查询遇到 503 得不到结论，因此不会执行。不能为 503 签发否定结论。
- 两个应用都不缓存报告，也不在失败时显示上一次结论。

## 7. 业务端与追溯台

||业务端|追溯台|
|---|---|---|
|给谁用|发起任务的用户|想核对某次执行的人，面试时是讲解者|
|能做什么|提交需求、确认或撤销授权、再次确认付款、查看订单或预约结果|从执行点反查调用链、字段来源、偏移、历史授权和证据缺口|
|用什么语言说话|商品、金额、会议时间|事件、签名、来源、依据|
|对平台|签名操作 + 只读查询|只有只读查询|
|对编排智能体|转交凭证|不能访问|

- **衔接点：** 业务端的订单、付款和预约结果各有“查看调用链”，带执行事件编号打开追溯台。追溯台不提供授权和付款按钮，需要确认时链接回业务端。
- 业务端证据核验失败或平台不可用时必须明确提示，不能显示“成功”。
- 业务端只做采购和会议预约两种流程，不做商品目录、购物车、注册登录和真实支付。
- 业务端的“模拟智能体的表现”按选择筛选，业务判断、追溯规则和防篡改教学都留在业务端。智能体目录和只读调用链归追溯台。详见 [ADR 0062](../adr/0062-two-sites.md)。
- 两个网站各有自己的 HTML、Vite 和根路径。业务端兼容 /app、/trace、/workbench 和 /agents。旧案例页返回业务端首页。首页 `/` 只展示教学示例，`/app` 负责提交需求，`/:id` 核对订单，三个已发布的场景链接仍可预填选项。

### 两个应用如何认出同一位用户

业务端继续读取 Path=/api 的 agent_trust_owner。/api/handoff 从已校验的会话计算只读摘要，生成 no-store 的自动提交表单。外部脚本和手动按钮都执行顶层导航。交接页的 Referrer-Policy 为 strict-origin。摘要只进请求体和追溯台的查看 Cookie，不能放入链接或日志。

追溯台严格校验来源、字段和长度后设置 Path=/trace-api 的 agent_trust_viewer。两个 Cookie 都不指定 Domain，启用 HttpOnly、SameSite=Strict，线上使用 Secure。追溯台用独立查询令牌和 X-Subject 读取证据。没有查看凭据时提示从业务端进入，智能体目录无需会话。

### 服务端

只有 POST /trace-api/session 可以建立查看会话。其他追溯接口仍只允许 GET。

业务端的路径延续原有任务路径，便于复用现有脚本：

- `/api/tasks`、`/api/events`、`/api/agents` 下的提交、确认、撤销和任务查看路径不变。反查报告、对账和检查点移到追溯台。
- 新增 `POST /api/runs`，取代 `/run/v1/runs`。请求体仍是凭证的原始字节，上限 16384，只转发到配置的编排地址，不跟随重定向，超时 5 秒。只透传已知的成功响应与错误状态，规则照搬 `frontend/runProxy.mjs`。
- 提交和转交仍是两步。转交失败时任务已存在，用户可以看到并续发，与现状一致。

业务端从 Cookie 计算 `subject`，校验输入，生成 `messageId`，签名后发往平台。Cookie 名称、路径和哈希算法不变，因此旧任务仍属于原浏览器。

`DemoGuard` 的规则迁到业务端，追溯台另有一套只读限流。`/api/runs` 也受同一套来源检查和限流。注意每次操作会多占用一次请求额度，按实测决定是否调整 60 次/分钟。

编排智能体的容器入口会检查 `Origin`、`X-Demo-Client` 和内容类型，业务端须按原值带上，Rust 代码不用改。

## 8. 部署

- 新增两个应用的发布包与 `podman/business.yaml`、`podman/trace.yaml`。`release/app.jar` 继续表示平台，迁移检查逻辑不变。
- Caddy 按主机名分流，各站仅开放自身页面与对应接口，`/run/*` 返回 404，平台不再挂 Caddy socket。宿主模式改为 run/business.sock 和 run-trace/trace.sock。
- 编排不再使用 `RUN_SOCKET`，统一走现有的 `run-inlet` TCP 入口。
- 网络：新增业务端与平台、业务端与编排、追溯台与平台三条内部网络。追溯台连不到编排、智能体和数据库。同时移除 Caddy 到平台和编排的连接。平台的两个入口都不对外。
- 启动顺序：数据库、平台、智能体与执行方、编排、业务端、追溯台、Caddy。停止顺序相反。
- 同步修改 `payload.py`、`build.py`、`stack.py`、`manage.py`、`update.py`、`rehearsal/` 和发布检查。更新程序会拒绝不认识的文件，因此要先手动升级服务器上的部署脚本，再发布新包。
- 新增私密文件：业务端私钥、两个查询令牌。纳入备份检查，日志与发布包中不得出现。
- 内存：现有容器上限合计 3008 MiB，激活检查要求实际占用低于 3072 MiB。两个应用各先设 96 MiB【默认】，在演练环境实测后再定，必要时下调平台上限。

V24 只追加表。旧 JAR 禁用 Flyway 且只读时已实测能复验新任务，但看不到业务端签名。涉及迁移的自动切换仍保留人工恢复锁。

## 9. 实施步骤

每步单独提交。第 3 至 5 步在同一分支完成后再合入，避免出现只凭令牌就能替用户确认授权的中间版本。

每步先跑受影响的测试，完成后跑 `./scripts/check.sh`。步骤 3、4、5、6 改到签名、存储或进程边界，提交前跑 `./scripts/check.sh full`。`check.sh` 和 CI 要随目录调整一起更新，不能让新应用的检查漏跑。

### 步骤 1：区分故障与证据受损

- 修改 `EvidenceJournal`、错误映射和相关测试。
- 验收：取消数据库查询、锚点文件不可读时返回 503。五类篡改仍为 422。执行方在两种情况下都不执行。

### 步骤 2：建立应用骨架

- 按第 2 节建立当前需要的 `apps/business` 和 `apps/shared`，`apps/trace` 到步骤 6 再建。加入跨语言签名与用户标识样例。平台结构不动。
- 验收：接口与报告不变，全部现有检查通过。

### 步骤 3：平台接收客户端签名

- 实现 `ClientKeys`、`ClientProtocol`、V24、复验规则和报告字段。`MandateService` 与 `TaskDeclarations` 改为接收已验签的消息。
- 浏览器入口此时仍在，只供分支内过渡。
- 验收见第 10 节的签名与复验部分。

### 步骤 4：启动业务端

- 实现业务端服务端，暂时承载现有全部页面。迁移会话、限流和 Caddy 连接器，前端改用 `/api/runs`，删除 `runProxy`。
- `local_stack.py` 增加业务端进程、密钥、令牌和端口。已有开发环境只补缺少的业务端身份，不重建其他密钥。
- 验收：浏览器全流程与 19 个场景通过。

### 步骤 5：关闭平台的旧入口

- 删除平台的 `/api`、Cookie 和无签名写入方法，启用只读查询接口。
- 架构检查增加：平台无 Cookie、无 POST 类 MVC 接口；业务端无数据库驱动和平台私钥，出站目标只有平台与编排。
- 更新 AGENTS.md、SYSTEM_ARCHITECTURE、TRUST_MODEL、DATABASE_DESIGN 和 TASKS，新增 ADR。

### 步骤 6：分出追溯台

- 先给出两个应用的页面原型并在本机截图自查，再按补充授权直接实现。
- 建立追溯台进程、查看 Cookie、独立令牌和网络，把追溯页面移过去，删除 `frontend`。
- 验收：在业务端完成一次采购和一次预约，从结果进入追溯台还原调用链。旧链接仍可打开。

### 步骤 7：部署与演练

- 实现第 8 节，跑完整演练，包括升级、回退和内存实测。上线需另行授权。

## 10. 验收

**签名与绑定**

1. 五类操作的原件都能从数据库取出，以业务端公钥离线验签。
2. 以下消息被拒绝并留下拒收记录：智能体私钥签名、停用公钥签名、kind 不符、过期、未知字段。
3. 旧声明的确认、换用申请摘要、错误的授权版本都不能产生事件。
4. 同一字节并发提交 8 次，只产生一个任务或一个事件，响应相同。同一 `messageId` 换内容返回 409。

**复验**

5. 修改、删除或互换 `client_messages`，读取返回 422。
6. 升级前创建的任务仍可复验，显示“仅平台记录”。升级后继续操作的旧任务，可以从无签名过渡到有签名，不能反过来。
7. 扩大授权时，自动撤销与新确认正确关联。
8. 仅公钥只读进程能复验新旧任务。

**隔离**

9. 查询令牌不能写入。没有签名的写入一律失败。另一个浏览器读不到任务。
10. 业务端和追溯台进程没有数据库地址、口令和平台私钥，网络上也连不到数据库。
11. 任务运行中强制结束业务端，已启动的运行继续采集。重启后从执行点仍能追溯出完整调用链。需要用户再次确认的付款会等到业务端恢复。业务端停掉时，追溯台仍能查看已有任务。
12. 停掉平台后，两个应用都显示不可用，不显示旧结论。

**应用分工**

13. 追溯台进程没有任何私钥，除交接请求外，`/trace-api` 拒绝 GET 以外的方法。查看 Cookie 发到业务端不能通过认证，浏览器不会把会话 Cookie 发给追溯台。平台不可用或证据核验失败时，业务端不显示成功。

**回归**

14. 19 个场景、未知任务、结算并发、对账、字段来源、偏移定位、历史授权和浏览器测试结论不变。

具体命令以当时的 README 和 `docs/testing/TEST_STRATEGY.md` 为准。记录实测结果、失败和未覆盖项。

## 11. 动手前可以调整的默认选择

1. 只允许一个签名客户端，即业务端。
2. 本地平台查询端口取 `base+17`，追溯台取 `base+18`。
3. 两个应用的内存上限各先设 96 MiB。
4. `fixture` 暂时保留在平台凭证中，以后单独移除。

## EVID-82 · 核验失败与暂时不可用

503 表示未完成核验。422 按检查类别定位，能确定时返回事件号和事件 ID。 详见 [ADR 0066](../adr/0066-verification-errors.md)。
