<h1 align="center">AgentTrust</h1>

<p align="center"><strong>从任意关键执行点，反向重建多智能体调用链。</strong></p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-25-0b6e6e" alt="Java 25">
  <img src="https://img.shields.io/badge/Spring_Boot-4.2-0b6e6e" alt="Spring Boot 4.2">
  <img src="https://img.shields.io/badge/PostgreSQL-19-0b6e6e" alt="PostgreSQL 19">
  <img src="https://img.shields.io/badge/%E7%AD%BE%E5%90%8D-Ed25519-10263b" alt="Ed25519 签名">
</p>

<p align="center">
  <a href="https://agenttrust.qifanwu.me/">在线演示</a> ·
  <a href="docs/README.md">文档目录</a> ·
  <a href="docs/architecture/SYSTEM_ARCHITECTURE.md">系统架构</a> ·
  <a href="docs/protocol/SELF_DESCRIPTION.md">协议</a> ·
  <a href="docs/protocol/TRACE_REPORT.md">追溯报告</a> ·
  <a href="#本地运行">本地运行</a>
</p>

<p align="center">
  <img src="docs/images/hero.png" alt="从付款申请 #39 往回查到用户原文 #1 的追溯路径，收款方在 #39 第一次改变" width="100%">
</p>

多个智能体协作完成一次付款或预订后，留下来的往往只有结果。AgentTrust 是一个独立的证据平台，用 Java 和 PostgreSQL 实现。它在协作过程中收集各方签名的证据，事后给它一张收款回执，就能查出这笔钱是谁申请付的，当时依据哪一版授权。金额从哪里来，在哪一步变过，也能一路查到源头。

平台只处理证据，不判断业务。它不认识“采购”或“会议”，也不评价智能体选得好不好。接入新的智能体或场景时，由管理员批准公钥和契约，平台代码不用改。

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

<p align="center">
  <img src="docs/images/architecture.png" alt="业务端、追溯台、证据平台、智能体与执行方之间的签名写入和只读查询关系" width="100%">
</p>

业务端和智能体把签名消息写入平台，追溯台只能读取。平台独占数据库和平台私钥，执行方拿到结论后自行决定是否执行。业务端也凭查询令牌读取结果，并把运行凭证转交给编排智能体，图中省略了这两条线。

### 1. 采集：每一方为自己说的话签名

- 编排方登记每次调用，被调用方签名上报结果，编排方再确认收到。两边都留下记录，因此能发现漏报和前后不一致。
- 平台先核验原始字节的 Ed25519 签名，通过后才解析内容。不同类型的消息使用不同的签名域，不能互相冒充。
- 智能体用契约说明自己的动作、输出字段和字段来源。契约要经过管理员批准，用户授权时冻结当时的版本。以后契约更新，旧任务仍按旧版本核对。

### 2. 保存：历史改动后能被发现

每条事件都接在前一条之后，平台对新的链头签名：

<p align="center">
  <img src="docs/images/hash-chain.png" alt="每个事件的链头包含前一个链头、本事件摘要和平台答复摘要" width="100%">
</p>

```text
链头ₙ = SHA-256( 链头ₙ₋₁ ‖ 事件摘要ₙ ‖ SHA-256(平台答复ₙ) )
签名ₙ = Ed25519( 平台私钥, 链头ₙ )
```

事件摘要里包含原始消息的摘要，签名原件也一并保存。中间任何一条被改动、删除或调换位置，复验都会失败。数据库被整体回滚到旧状态时，链条本身看不出问题，需要另外配置[独立锚点](docs/deployment/ANCHOR_PUBLISHER.md)来发现。

### 3. 重建：每次查询都从数据库重新核验

平台在只读的可重复读事务中取出完整任务历史，逐条核对摘要、链头和签名，再核对契约、授权与结论绑定。原来的智能体不必在线，只有公钥的独立进程也能完成复验。

任何一项不通过，整份报告都会被拒绝，返回 `422 UNTRUSTED_EVIDENCE`，不会给出部分结果。错误中会说明哪项检查失败，能定位时附带事件号。数据库或锚点暂时读不到时返回 `503`，不会被当成证据受损。

### 4. 反向追溯：只沿真正的依赖往回走

平台用 20 种关系连接事件，例如调用、使用和执行依据。它从选中的执行点出发，按广度优先遍历找出上游。

<p align="center">
  <img src="docs/images/backward-trace.png" alt="从付款回执 #46 往回查到规划 #7，询价 B 提供了却没有被引用" width="100%">
</p>

图中从付款回执 #46 向左查找。全部事件分成三组：

|分组|内容|
|---|---|
|上游|沿依赖关系能到达的事件|
|辅助证据|同一次调用的确认、其他查询或冲突记录|
|旁支|没有被采用的输入、其他授权下的调用和后续操作|

有两条规则避免把无关事件算成原因。提供了却没有使用的数据不会扩展上游。用户对某份申请的确认，也不会因为后续调用沿用同一张凭证而把那份申请带进来。

同一任务换一个起点，得到的调用链也不同。从接单回执往回查时，后来的付款只会出现在旁支里。

在追溯台点击调用图上的任一节点，就能从该事件重新追溯。下图是一次“调高付款金额”的模拟，金额在付款申请 #39 首次偏移。画布会在新报告核验通过后原地更新，展开的旁支仍按当时的授权分组。页面怎样使用这份报告，见[追溯报告](docs/protocol/TRACE_REPORT.md#页面怎样使用报告)。

<p align="center">
  <img src="docs/images/trace-workspace.png" alt="追溯台的调用链工作台，左侧是调用图，右侧是付款申请的证据详情" width="100%">
</p>

### 5. 字段来源与偏移：精确到每个值

契约为输出字段注明来源，平台据此逐个核对：

|来源|平台怎么处理|
|---|---|
|`copied`、`selected`|与上游的值逐字比较，不同就标为偏移|
|`witnessed`|核对工具签名回执中的对应字段|
|`computed`|列出声明用到的输入，不复算公式|
|`external`、`generated`|标明是外部文本或自行产生，不当作已核验|

<p align="center">
  <img src="docs/images/field-drift.png" alt="收款方从接单回执到编排登记都是 A，在付款申请 #39 变成 B" width="100%">
</p>

字段之间的依赖会递归展开成一张图。发现偏移时，平台指出最早能观察到变化的位置，并列出受影响的下游字段、调用和执行申请。来源一旦中断，后面再怎么原样复制，也不会重新变成可信来源。

上游和结果的值相同，也不代表来源完整。如果登记时没有记录必需字段的转交，平台仍会指出这个缺口。新查询按现行规则评估，历史签名结论和回执引用保持原样。见[必要转交](docs/protocol/TRACE_REPORT.md#必要转交)。

### 6. 签名结论：执行前可以查询

执行方在动手之前，可以就一份具体申请向平台查询。平台核对证据和授权后，签发最长两秒有效的结论：

|结论|含义|
|---|---|
|`TRUSTED`|证据完整，操作在授权范围内|
|`NEEDS_APPROVAL`|需要用户对这份申请再次确认|
|`INCOMPLETE`|调用、字段来源或必要转交记录不完整|
|`DEVIATION`|出现偏移或越权，或授权已撤销，附带原因代码|

是否执行由执行方决定。执行后，它提交签名回执并注明依据的结论。以后从回执往回查时，平台沿这份绑定找到当时那份结论，不会错用同一申请的其他查询。

### 7. 从回执核对委派、输入和判定

一份报告还会回答三个更细的问题：

|问题|怎样查|
|---|---|
|调用权是谁转交的|沿本次调用实际使用的凭证逐级回查委派链|
|智能体收到了哪些输入|分别列出提供、签收、运行时可见、声明使用和选择|
|结论当时为什么这样判|对照原始签名结论、签发前回放和现行评估|

主路径完整时，执行仍可能被同版授权下另一笔未确认的调用阻塞，报告会单独指出。

专项演示让两个子智能体争用同一个执行名额，留下一张模拟回执和一份被拒申请，再停掉全部智能体，由独立的公钥进程重建。先运行下方的 `full`，再执行 `python3 -B -m scripts.experiments.evidence --browser`。在业务端选[重复派单](docs/DEMO_GUIDE.md#从业务端追查三种情况)也能对照两条一级委派链。其他采购和会议仍使用单层调用。见[协议](docs/protocol/SELF_DESCRIPTION.md#6-受限委派和输入证据)和[重建实验](docs/experiments/README.md)。

## 追溯准不准

重建实验让五种方法从同样的 1,308 个起点往回查，再与预先定好的答案比较。只有区分每种关系的语义遍历全部找对。

<p align="center">
  <img src="docs/images/methods.png" alt="五种追溯方法完全正确的比例：时间线 1.2%，父级调用 16.5%，全部关系 10.6%，模拟 Span Links 77.0%，本项目 100%" width="760">
</p>

图和答案都是为实验构造的，这个比例不能当作线上准确率。Span Links 是按它的信息条件模拟的。方法、原始数据和耗时见[重建实验](docs/experiments/README.md)。

## 平台证明不了什么

签名能证明谁报告了什么，报告的内容是否属实需要另行核实。

- **业务对错**　实际订单和追溯台只列出候选、选择和引用，不评价选得好不好。示例中的价差由首页和规则教学单独解释。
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

想读源码，可以从 `QueryApi.trace` 开始，沿[读取与复验](docs/architecture/SYSTEM_ARCHITECTURE.md#读取与复验)列出的路径往下看。数据库部分见[数据库设计](docs/architecture/DATABASE_DESIGN.md)。

## 本地运行

仓库附带一套演示环境，用来产生证据和查看结果。`apps` 中有模拟下单的业务端和只读的追溯台，`mock-agents` 中有 13 个模拟智能体与执行方。商户、日历和付款都是模拟的，没有接入真实模型或支付。

需要 Java 25、PostgreSQL 19、Rust、Bun、Node.js、OpenSSL 3 和 Python 3.11+。

> **升级警告**　不要连接已有的开发库或线上库。新程序启动时会自动执行 Flyway 迁移，其中 V22 会删除旧协议的任务和业务表，不能撤回。已有数据请先阅读[清理说明与只读计数 SQL](docs/architecture/DATABASE_DESIGN.md#不可逆的迁移)并完成备份。

第一次运行请使用新的工作目录。在项目根执行：

```sh
./scripts/local-db.sh start
export AGENT_TRUST_TEST_ONLY=1
python3 -B scripts/local-stack.py start
```

1. 打开业务端 <http://127.0.0.1:5173/>，在首页对照三种比价示例。点“开始模拟采购”或“体验漏用低价”，核对需求后确认授权并付款。也可以从“提交需求”自行选择采购或会议。
2. 在收款回执旁点“查看调用链”，追溯台 <http://127.0.0.1:5174/> 会以这张回执为起点显示调用链。
3. 再试一次“调高付款金额”，从付款申请进入，查看首次偏移。

更多场景见[演示指南](docs/DEMO_GUIDE.md)。不想在本机运行，可以直接用线上的[业务端](https://agenttrust.qifanwu.me/)提交模拟需求，再从申请或回执打开[追溯台](https://agenttrust-trace.qifanwu.me/)。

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
- 本地启动器会自动批准仓库里的智能体契约，正式部署需要管理员审核，见[部署说明](docs/deployment/DEPLOYMENT.md#批准身份与契约)。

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

前两条选一条即可。后四条复用构建产物，需要先跑完 `full`，再逐条运行。其他专项见[测试策略](docs/testing/TEST_STRATEGY.md)，最近结果见[验收记录](docs/testing/TEST_RECORDS.md)。参与开发请先读[开发约定](AGENTS.md)。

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
