# AgentTrust

**从任意关键执行点，反向重建多智能体调用链。**

多个智能体协作完成一次付款或预订后，留下来的往往只有结果。AgentTrust 是一个独立的证据平台，用 Java 和 PostgreSQL 实现。它在协作过程中收集各方签名的证据，事后给它一张收款回执，就能查出这笔钱是谁申请付的、当时依据哪一版授权，以及金额从哪里来、在哪一步变过。

平台只处理证据，不判断业务。它不认识“采购”或“会议”，也不评价智能体选得好不好。接入新的智能体或场景时，由管理员批准公钥和契约，平台代码不用改。

[系统架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [AgentTrust 自描述证据协议（v60）](docs/SELF_DESCRIPTION.md) · [追溯报告](docs/architecture/TRACE_REPORT.md) · [测试记录](docs/testing/TEST_STRATEGY.md) · [学习路线](docs/learning/README.md)

## 从一个执行点能查到什么

|想知道|平台依据什么回答|
|---|---|
|谁发起了这次执行，对应哪份申请|各方签名的调用登记、结果和执行回执|
|执行方当时依据哪份结论|回执中的摘要与平台保存的结论信封精确匹配|
|哪些上游数据真正被用到，哪些给了却没用|智能体在签名结果中声明的 `used` 和 `selected`|
|金额或收款方最初由谁提供|逐字段的来源关系，一直追到签名参数或工具回执|
|参数在哪一步变了，影响了谁|比较上游原值、转交值和结果值，定位首次可观察偏移|
|当时有效的是哪一版授权|执行时绑定的授权、声明和用户请求，后来的撤销不会改写它|
|现有证据够不够|列出未上报、未确认或来源缺失的位置|

## 证据平台怎么工作

```mermaid
flowchart LR
    S[用户操作、智能体上报、执行回执] -->|签名信封| V[验签与契约核对]
    V --> J[追加事件并签名链头]
    J --> D[(PostgreSQL)]
    D -->|一致快照| R[复验完整历史]
    R --> G[重建调用关系]
    G --> B[反向追溯]
    G --> F[字段依赖与偏移]
    R --> C[签名结论]
    C -->|执行方查询| X[执行方自行决定]
```

### 1. 采集：每一方为自己说的话签名

- 编排方登记每次调用，被调用方签名上报结果，编排方再确认收到。两边都留下记录，因此能发现漏报和前后不一致。
- 平台先对原始字节验证 Ed25519 签名，通过后才解析内容。不同类型的消息使用不同的签名域，不能互相冒充。
- 智能体用契约说明自己的动作、输出字段和字段来源。契约须经管理员批准，用户授权时冻结当时的版本。以后契约更新，旧任务仍按旧版本核对。

### 2. 保存：历史改动后能被发现

每条事件都接在前一条之后，平台对新的链头签名：

```text
链头ₙ = SHA-256( 链头ₙ₋₁ ‖ 事件摘要ₙ ‖ SHA-256(平台答复ₙ) )
签名ₙ = Ed25519( 平台私钥, 链头ₙ )
```

事件摘要里包含原始消息的摘要，签名原件也一并保存。改动、删除或调换中间的任何一条，复验都会失败。数据库被整体回滚到旧状态时，链条本身看不出问题，需要另外配置[独立锚点](docs/architecture/ANCHOR_PUBLISHER.md)来发现。

### 3. 重建：每次查询都从数据库重新核验

平台在只读的可重复读事务中取出完整任务历史，逐条核对摘要、链头和签名，再核对契约、授权与结论绑定。原来的智能体不必在线，只有公钥的独立进程也能完成复验。

任何一项不通过，整份报告都会被拒绝，返回 `422 UNTRUSTED_EVIDENCE`，不会给出部分结果。检查类别和可定位的事件随错误返回。数据库、事务或锚点读取失败单独返回 `503`，不会被当成证据受损。

### 4. 反向追溯：只沿真正的依赖往回走

平台按调用、授权、数据使用和执行依据等 20 种关系连接事件，再从选中的执行点出发，用广度优先遍历找出上游。结果分成三组：

|分组|内容|
|---|---|
|上游|沿依赖关系能到达的事件|
|辅助证据|同一次调用的确认、其他查询或冲突记录|
|旁支|没有被采用的输入、其他授权下的调用和后续操作|

有两条规则避免把无关事件算成原因。提供了却没有使用的数据不会扩展上游。用户对某份申请的确认，也不会因为后续调用沿用同一张凭证而把那份申请带进来。

同一任务换一个起点，得到的调用链也不同。从接单回执往回查时，后来的付款只会出现在旁支里。

点击调用图节点即可从该事件反向追溯。在同一任务的事件图里切换起点时，画布保持打开，新报告核验通过后原地更新。只想核对原件时，可在详情里选择「查看事件」。蓝色虚线显示直接下一步，点连线旁的加号可展开中间步骤。手机上从底部打开证据详情，任务历史可在右上角查看。展开旁支仍按当时的授权分组。某版授权没有引用的结果与某个调用收到却未使用的输入分别展示。详见[调用链工作台](docs/learning/49-trace-workspace.md)。

### 5. 字段来源与偏移：精确到每个值

契约为输出字段注明来源，平台据此逐个核对：

|来源|平台怎么处理|
|---|---|
|`copied`、`selected`|与上游的值逐字比较，不同就标为偏移|
|`witnessed`|核对工具签名回执中的对应字段|
|`computed`|列出声明用到的输入，不复算公式|
|`external`、`generated`|标明是外部文本或自行产生，不当作已核验|

字段之间的依赖会递归展开成一张图。发现偏移时，平台指出最早能观察到变化的位置，并列出受影响的下游字段、调用和执行申请。来源一旦中断，后面再怎么原样复制，也不会重新变成可信来源。

即使上游和结果都签了 2，若登记没有记录必需字段的转交，平台仍会指出缺口。新查询按现行规则评估，历史签名结论及回执引用保持原样。见[转交与历史追溯](docs/learning/48-transfer-integrity-and-historical-projection.md)。

### 6. 签名结论：执行前可以查询

执行方在动手之前，可以就一份具体申请向平台查询。平台核对证据和授权后，签发最长两秒有效的结论：

|结论|含义|
|---|---|
|`TRUSTED`|证据完整，操作在授权范围内|
|`NEEDS_APPROVAL`|需要用户对这份申请再次确认|
|`INCOMPLETE`|调用、字段来源或必要转交记录不完整|
|`DEVIATION`|出现偏移、越权、撤销等情况，附带原因代码|

是否执行由执行方决定。执行后，它提交签名回执并注明依据的结论。以后从回执往回查时，平台沿这份绑定找到当时那份结论，不会错用同一申请的其他查询。

### 7. 从回执核对委派、输入和判定

在追溯台展开「证据详情」。委派链沿本次调用实际使用的凭证逐级回查。输入证据分别显示提供、签收、运行时可见、声明使用和选择。判定依据把原始签名结论、签发前回放和现行评估分开。主路径完整时，同版授权下另一笔未确认调用仍可能阻塞执行。

专项演示让两个子智能体并发申请同一执行名额。保留一张真实模拟回执和一份被拒申请，停掉智能体后使用独立公钥进程重建。先运行下方 `full`，再执行 `python3 -B -m scripts.experiments.evidence --browser`。常规采购和会议仍使用原有单层调用。[协议扩展](docs/SELF_DESCRIPTION.md#受限委派和输入证据) · [实验报告](docs/experiments/README.md) · [五篇练习](docs/learning/README.md)

## 平台证明不了什么

签名能证明谁报告了什么，报告的内容是否属实需要另行核实。

- **业务对错**　实际订单和追溯工作台只列出候选、选择、引用和来源。首页和规则教学单独解释示例中的价差，见[练习 54](docs/learning/54-evidence-only-workspace.md)。
- **内心过程**　`used` 和 `selected` 来自智能体的声明，无法证明它内部如何决定。
- **没有上报的事**　双方串通隐瞒整个调用，或执行方隐瞒台账时，平台无从得知。
- **密钥泄露**　持有平台私钥的人可以伪造历史。业务端私钥泄露后，用户确认也可以被伪造。
- **已经发生的执行**　结论签发后授权才被撤销，平台能记录先后，但无法收回执行。

## 平台代码

代码在 `backend/src/main/java/com/agenttrust`，使用 Java 25、Spring Boot 4.2、JdbcClient 和 Flyway。

|目录|职责|
|---|---|
|`protocol`、`contract`|签名信封、身份目录和契约规则|
|`evidence`|平台密钥、摘要和锚点|
|`ledger`|写入事件，复验历史，签发凭证与结论|
|`trace`|反向追溯、字段依赖、授权历史和偏移分析|
|`persistence`|全部 SQL 与数据库映射|
|`web`|签名写入和只读查询，各用一个端口|

写入口只接受签名消息，查询口只读，并要求单独的令牌。主要的查询接口是 `GET /v1/query/events/{id}/trace-report`，返回以该事件为起点的完整报告。

想读源码，可以从[一张回执的反向追溯](docs/learning/39-backward-trace.md)开始，再看[字段依赖](docs/learning/42-recursive-field-dependencies.md)、[历史授权](docs/learning/43-historical-authorization-context.md)和[偏移定位](docs/learning/44-drift-analysis.md)。数据库部分见[访问层说明](docs/learning/45-postgres-reconstruction.md)。

## 本地运行

仓库附带一套演示环境，用来产生证据和查看结果。`apps` 中有模拟下单的业务端和只读的追溯台，`mock-agents` 中有 13 个模拟智能体与执行方。商户、日历和付款都是模拟的，没有接入真实模型或支付。

需要 Java 25、PostgreSQL 19、Rust、Bun、Node.js、OpenSSL 3 和 Python 3.11+。

> **升级警告**　不要连接已有的开发库或线上库。新程序启动时会自动执行 Flyway 迁移，其中 V22 会删除旧协议的任务和业务表，不能撤回。已有数据请先阅读[清理说明与只读计数 SQL](docs/database/DATABASE_DESIGN.md)并完成备份。

第一次运行请使用新的工作目录。在项目根执行：

```sh
./scripts/local-db.sh start
export AGENT_TRUST_TEST_ONLY=1
python3 -B scripts/local-stack.py start
```

1. 打开业务端 <http://127.0.0.1:5173/>，在首页对照三种比价示例。点「开始模拟采购」或「体验漏用低价」，核对需求、确认授权并付款。也可以从「提交需求」自行选择采购或会议。
2. 在收款回执旁点「查看调用链」，追溯台 <http://127.0.0.1:5174/> 会以这张回执为起点显示调用链。
3. 再试一次「调高付款金额」，从付款申请进入，查看首次偏移。

更多场景见[演示说明](docs/DEMO_GUIDE.md)。[业务端](https://agenttrust.qifanwu.me/)和[追溯台](https://agenttrust-trace.qifanwu.me/)跟随 `deploy` 分支发布。请先在业务端提交模拟需求，再从申请或回执打开对应调用链。

用完后停止，数据和密钥会保留：

```sh
python3 -B scripts/local-stack.py stop
./scripts/local-db.sh stop
```

<details>
<summary>再次启动、端口与密钥</summary>

- 以后再启动，只需设置 `AGENT_TRUST_TEST_ONLY=1` 并运行 `local-stack.py start`，数据库会一起启动，停止时也会一起关闭。
- `AGENT_TRUST_TEST_ONLY=1` 让演示只使用测试库 `agent_trust_test`。开新终端后要重新设置，否则会连到开发库。
- 数据库默认端口是 55432。端口被占用时，在第一条命令之前设置 `AGENT_TRUST_DB_PORT`，之后的终端也要保持一致。其他端口见 `python3 -B scripts/local-stack.py --help`。
- 密钥和台账都在本目录的 `.local` 中，不要提交，也不要从其他工作目录复制。
- 本地启动器会自动批准仓库里的智能体契约，正式部署需要管理员审核，见[部署说明](docs/deployment/DEMO.md)。

</details>

## 验证

|命令|范围|
|---|---|
|`./scripts/check.sh`|日常检查。单元测试，加上采购、金额偏移和会议预约三个场景|
|`./scripts/check.sh full`|提交前运行。5 个代表场景，另有篡改、跨进程复验和 32 路同票付款|
|`python3 -B -m scripts.integration.browser`|使用独立测试身份和临时 schema，在 Chrome 验收两站构建产物|
|`python3 -B -m scripts.integration.scenarios60`|全部 19 个场景和多版授权|
|`python3 -B scripts/settlement-scenarios.py stress`|并发与故障恢复|
|`python3 -B -m scripts.integration.transfer_integrity --browser`|独立签名契约、必要转交缺口和只读重启后的页面|

前两条选一条即可。后四条复用构建产物，需要先跑完 `full`，再逐条运行。其他专项和最近结果见[测试策略](docs/testing/TEST_STRATEGY.md)，参与开发请先读[开发约定](AGENTS.md)。

## 相关研究

项目没有在下列论文的基准上做实验，论文结论也不外推到本项目。

### 影响过项目思路

早期实验借鉴了以下四篇论文。

- [Prefix Executability](https://arxiv.org/abs/2610.40444)：检查调用序列的每个前缀，而不只看最终成功。
- [Task Success Is Not Enough](https://arxiv.org/abs/2610.34167)：关注任务完成之外的越权副作用。
- [Tracing Agentic Failure from the Flow of Success](https://arxiv.org/abs/2607.12747)：从成功轨迹定位失败步骤。早期实验借鉴过，相关代码已移除。
- [VerifyMAS](https://arxiv.org/abs/2605.17467)：先验证失败假设，再定位责任智能体。

### 相近工作对照

这些工作与项目要解决的问题相近，列在这里供比较，不表示项目实现了其中的机制。

**执行前核对调用路径**

- [Path-based Access Control for Enterprise Networks](https://www.cs.columbia.edu/~angelos/Papers/2008/isc-store.pdf)（Burnside、Keromytis，ISC 2008）：服务先暂缓请求，等上游路径信息到达并核对节点和顺序后才放行。本项目的检查集中在执行网关，不在每个服务上。
- [eMicro](https://arxiv.org/abs/2608.05300)（Putra 等，CCS 2026）：用 eBPF 追踪微服务的多跳请求，并按调用序列实时控制访问。本项目在应用层采集，看不到绕过平台的调用。
- [in-toto](https://www.usenix.org/conference/usenixsecurity19/presentation/torres-arias)（Torres-Arias 等，USENIX Security 2019）：用签名保护软件供应链从立项到部署的各个步骤。本项目把契约清单绑定在授权事件中，结论由 VERDICT 保护。

**调用者身份与委托链**

- [Quire](https://www.usenix.org/conference/usenixsecurity11/quire-lightweight-provenance-smart-phone-operating-systems)（Dietz 等，USENIX Security 2011）：在 Android 上跟踪进程间调用链，应用可以选择按调用者的较低权限运行。
- [OpenBus 2.0](https://www2.tecgraf.puc-rio.br/press/publication/Maia2015/Maia2015.pdf)（Maia、Roenick，PUC-Rio 技术报告，2015）：由总线统一签发调用链，凭证被窃听后也不能伪造或重用。本项目的远程搜索角色各自签名，凭证接收者可在委派范围内继续登记，平台核验并签发下级凭证。
- [Context Lineage Assurance](https://arxiv.org/abs/2509.18415)（Malkapuram 等，2025，预印本）：用只追加的 Merkle 树记录智能体的多跳来源，供外部验证。本项目使用线性摘要链，没有 Merkle 证明。

**数据来源与因果追踪**

- [PACT](https://arxiv.org/abs/2605.11039)（Fan 等，2026，预印本）：为工具的每个参数规定可信来源，并在调用时核对。本项目按签名契约区分复制、选择、计算、见证、外部文本和自生成字段。
- [ARM](https://arxiv.org/abs/2604.04035)（Chinaei，2026，预印本）：把被拒绝的动作也放进来源图，防止智能体从拒绝结果中套取信息。本项目会单独记录越权尝试，但不分析拒绝结果对后续动作的影响。
- [Pivot Tracing](https://doi.org/10.1145/2815400.2815415)（Mace 等，SOSP 2015）：在运行时按先后因果关系关联跨组件事件，主要用于监控和诊断。
- [Linux Provenance Modules](https://www.usenix.org/conference/usenixsecurity15/technical-sessions/presentation/bates)（Bates 等，USENIX Security 2015）：在 Linux 内核中采集全系统的数据来源。[CamQuery](https://arxiv.org/abs/1808.06049)（Pasquier 等，CCS 2018）进一步支持在运行时分析这些记录。

**行业协议**

- [AP2](https://ap2-protocol.org/ap2/specification/)（v0.2 规范）：用相互关联的结账授权和付款授权保护智能体付款，并可作为争议证据。本项目只做模拟付款，没有接入 AP2。
