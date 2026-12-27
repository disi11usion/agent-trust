# AgentTrust 证据平台

智能体在协作中各自签名上报，平台把这些消息串成一条带签名的证据链。以后从链上的任意事件出发，都能查到它依赖的上游、当时的授权和每个字段的来源。

平台是一个独立的 Java 程序，也是整个仓库的核心。[业务端、追溯台](../apps)和[模拟智能体](../mock-agents/README.md)用来演示它，换成别的应用时平台代码不用改。想先看效果，可以从[项目首页](../README.md)进入在线演示。

- [单独启动](#单独启动)
- [接入自己的智能体](#接入自己的智能体)
- [查询一条调用链](#查询一条调用链)
- [配置](#配置)
- [代码结构](#代码结构)
- [修改和测试](#修改和测试)
- [限制](#限制)

## 平台的边界

平台开两个端口，默认都只监听本机：

|端口|用途|怎样确认来者|
|---|---|---|
|19100|接收签名消息，只有 POST|信封签名对应的公钥，由管理员事先登记|
|19110|只读查询和健康检查，只有 GET|查询令牌，健康检查除外|

数据库和平台私钥都由平台独占。唯一的出站请求是对账时读取执行方的清单，地址由管理员配置。

平台也不懂业务。它会查出收款方在哪一步被换掉，但不会评价选的商户是不是最便宜。得到 `TRUSTED` 的申请证据完整，操作也在授权范围内，要不要执行仍由执行方决定。

`ArchitectureTest` 会扫描主代码，出现演示场景的角色或动作名，或者在 `ExecutorClient` 之外发起网络请求，测试就会失败。

## 单独启动

需要 Java 25、PostgreSQL 19 和 OpenSSL。

> 程序启动时会自动执行数据库迁移，其中 V22 会永久删除旧协议的任务。请在新的工作目录里操作，已有数据的库先看[不可逆的迁移](../docs/architecture/DATABASE_DESIGN.md#不可逆的迁移)。

在仓库根目录准备数据库、平台密钥和一枚查询令牌：

```sh
./scripts/local-db.sh start
./scripts/local/init-keys.sh
mkdir -p .local/query
openssl rand -hex 32 > .local/query/business
```

然后构建并启动：

```sh
cd backend
./mvnw -DskipTests package
java -jar target/agent-trust-0.1.0-SNAPSHOT.jar --agenttrust.query.dir=../.local/query
```

另开一个终端，在仓库根目录检查：

```sh
curl http://127.0.0.1:19110/actuator/health
curl -H "Authorization: Bearer $(cat .local/query/business)" http://127.0.0.1:19110/v1/query/agents
```

第一条返回 `"status":"UP"`，第二条返回 `[]`，因为还没有登记智能体。想直接得到一条完整的证据链，请按[本地运行](../README.md#本地运行)启动整套演示。

用完后按 Ctrl+C 停止平台，再运行 `./scripts/local-db.sh stop` 关闭数据库，数据和密钥会保留在 `.local`。

## 接入自己的智能体

接入时不改平台代码，由管理员把公钥和契约放进身份目录，再重启平台。目录位置由 `agenttrust.agents.dir` 指定：

```text
<agentId>/keys/<公钥 DER 的 SHA-256>.pub
<agentId>/contracts/<契约文件的 SHA-256>.json
```

1. 为智能体生成 Ed25519 密钥，公钥导出为 DER 格式。私钥留在智能体那边。
2. 写一份契约，说明它有哪些动作，每个动作输出什么字段，字段从哪里来。可以参考 [`ComparisonAgent.json`](../mock-agents/contracts/ComparisonAgent.json)，格式见[契约内容](../docs/protocol/SELF_DESCRIPTION.md#32-契约内容)。
3. 把两个文件按上面的名字放好并重启。文件名与摘要不符，或这两个目录里混进了别的文件，平台会拒绝启动。以后更换公钥或契约，见[批准](../docs/protocol/SELF_DESCRIPTION.md#34-批准)。
4. 智能体启动后向 `/v1/evidence/manifests` 上报签名的自描述，每份最长有效 10 分钟，到期前要续报。之后用 `/v1/query/agents` 确认它已经登记。

执行方还要写进 `agenttrust.executors.file`，并提供 `GET /v1/calls/{taskId}` 供平台对账。用户的授权和撤销由业务端签名提交，它的公钥放在 `agenttrust.client.dir` 下的 `BusinessApp/keys`。

所有消息都用同一种信封 `{payload, keyId, signature}`。签名对象是 `AgentTrust/<kind>/v1\n` 加上 payload 的原始字节，先签名再做 base64。用其他语言实现时，可以拿 [`v60.json`](../mock-agents/protocol/v60.json) 里的样例核对。

[`unknown_task.py`](../scripts/integration/unknown_task.py) 从零接入了一组平台从没见过的打印智能体，适合照着写。

### 写入接口

|前缀|谁来调用|路径|
|---|---|---|
|`/v1/client`|业务端|`requests`、`renewals`、`grants`、`executions`、`revocations`|
|`/v1/evidence`|智能体|`manifests`、`declarations`、`calls`、`results`、`acks`、`runs/end`、`delegations`、`inputs`、`observations`|
|`/v1/evidence`|执行方|`conclusions`、`executions`|

没收到响应时，把原来的字节再发一次，平台会返回第一次的答复，不要改了内容重新签名。编号相同而内容不同，平台返回 409。执行回执尤其要小心，同一份申请出现两份不同的回执会被记为冲突，这份申请以后就不再可信。各消息的字段见[协议](../docs/protocol/SELF_DESCRIPTION.md)和[业务端签名消息](../docs/architecture/APPLICATIONS.md#签名消息)。

## 查询一条调用链

最常用的是事件报告。给它一个事件编号，例如收款回执，它返回以该事件为起点的上游、字段来源、授权和缺口：

```sh
curl -H "Authorization: Bearer $TOKEN" -H "X-Subject: $SUBJECT" \
  "http://127.0.0.1:19110/v1/query/events/$EVENT_ID/trace-report"
```

`X-Subject` 是任务所有者的摘要，由业务端在创建任务时写入，共 64 位小写十六进制。除了智能体列表，其他查询都要带上它。

|接口，前缀 `/v1/query`|返回|
|---|---|
|`/events/{id}/trace-report`|以该事件为起点的追溯报告|
|`/tasks`|该所有者最近的任务，最多 100 个|
|`/tasks/{id}/view`|整个任务的报告|
|`/tasks/{id}/reconciliation`|与执行方台账对账的结果|
|`/tasks/{id}/checkpoint`|一行历史锚点，可存到库外|
|`/agents`|已登记的智能体和契约|

每次查询都会从数据库重新核验整条历史，通过以后才生成报告。报告各字段的含义见[追溯报告](../docs/protocol/TRACE_REPORT.md)。

查询失败时先看状态码。422 表示证据没有通过核验，响应里的 `check` 说明是哪项检查，能定位时还有 `eventNo`。503 表示数据库或锚点暂时读不到，不能据此认为证据有问题。

## 配置

参数可以写在命令行，例如 `--agenttrust.keys=/path/to/keys`。

|配置|默认值|说明|
|---|---|---|
|`agenttrust.keys`|`../.local/evidence-keys`|平台密钥，换下来的旧公钥放在 `trusted` 子目录|
|`agenttrust.agents.dir`|空|智能体身份目录，留空时谁也登记不了|
|`agenttrust.client.dir`|空|业务端公钥目录|
|`agenttrust.query.dir`|空|查询令牌目录，识别 `business` 和 `trace` 两个文件。留空时查询一律返回 401|
|`agenttrust.executors.file`|空|对账用的执行方地址和令牌文件|
|`agenttrust.evidence.port`|19100|写入端口|
|`agenttrust.verify-only`|`false`|只用公钥复验，不加载私钥，写入端口默认也不开|
|`agenttrust.anchors`|空|锚点清单，用来发现数据库被整体回滚|

查询端口用环境变量 `AGENT_TRUST_QUERY_PORT` 修改，数据库端口用 `AGENT_TRUST_DB_PORT`。数据库密码在仓库根目录的 `.env` 里，由 `local-db.sh` 第一次启动时生成。

想换一台机器或换一个进程复验历史，给它公钥和原来的身份目录就够了，不需要私钥：

```sh
java -jar target/agent-trust-0.1.0-SNAPSHOT.jar \
  --agenttrust.verify-only=true --spring.flyway.enabled=false \
  --spring.datasource.hikari.read-only=true \
  --agenttrust.keys="$PUBLIC_KEYS" --agenttrust.agents.dir="$AGENTS" \
  --agenttrust.client.dir="$CLIENTS" --agenttrust.query.dir="$TOKENS"
```

`$PUBLIC_KEYS` 目录里只需要 `platform.pub`。自动推进锚点见[锚点发布器](../docs/deployment/ANCHOR_PUBLISHER.md)，正式部署见[部署与演练](../docs/deployment/DEPLOYMENT.md)。

## 代码结构

代码在 `src/main/java/com/agenttrust`，用 Spring Boot 4.2、JdbcClient 和 Flyway。

|目录|职责|
|---|---|
|`web`|写入端口、查询接口和令牌检查|
|`protocol`|信封验签，以及智能体和业务端的公钥|
|`contract`|解析契约，核对字段来源和授权范围|
|`directory`|智能体登记与续报|
|`ledger`|写入事件，复验历史，签发凭证与结论|
|`trace`|反向追溯、字段依赖、偏移分析和对账|
|`evidence`|平台密钥、摘要和锚点|
|`persistence`|全部 SQL 与数据库映射|
|`retention`|公开演示的过期清理|

第一次读，建议先跟一条消息进来，再跟一次查询出去：

- 写入从 `EvidenceListener` 开始，经 `AgentProtocol` 验签、锁定任务并核验历史，然后交给 `AgentCalls`、`CallResults` 或 `ExecutionSettlement`。业务端的消息走 `ClientProtocol`。
- 查询从 `QueryApi.trace` 开始，`EvidenceJournal` 读取并复验历史，`TraceReportBuilder` 生成报告，`BackwardTraceBuilder` 找出上游。
- 结论怎样得出，看 `DecisionEngine`。枚举的顺序就是判断顺序。

更完整的说明见[系统架构](../docs/architecture/SYSTEM_ARCHITECTURE.md)，表结构见[数据库设计](../docs/architecture/DATABASE_DESIGN.md)。

## 修改和测试

测试使用真实的 PostgreSQL，只连 `agent_trust_test` 库。先按上文启动过一次数据库，再运行：

```sh
AGENT_TRUST_TEST_ONLY=1 ../scripts/local-db.sh start
./mvnw spotless:apply
./mvnw verify
```

只想跑一个测试类时，用 `./mvnw -Dtest=ContractTest test`。提交前在仓库根目录运行 `./scripts/check.sh full`，它会连同模拟智能体一起验证。其他专项见[测试策略](../docs/testing/TEST_STRATEGY.md)。

有几处改动容易影响已有数据：

- `EvidenceEvent` 的字段参与摘要计算，增删或改名都会让旧任务无法复验。
- 已经执行过的 Flyway 迁移不能再改，只能追加新的。
- 验签要用收到的原始字节，不能解析后重新序列化再算。
- 等待网络时不能持有数据库事务，`ExecutorClient` 会检查这一点。

## 限制

- 签名能证明是谁说的，说得对不对要另外核实。各方串通不上报时，平台也看不到。
- 一个任务最多 256 个事件，一条消息最大 32768 字节。
- 写入端口同时处理 64 个请求，另有 128 个可以排队 1.5 秒，再多就返回 429。
- 没有生产级登录，也没有审批契约的界面。
- 没有配置锚点时，数据库被整体换成旧备份，平台发现不了。

详细的假设见[信任模型](../docs/architecture/TRUST_MODEL.md)。
