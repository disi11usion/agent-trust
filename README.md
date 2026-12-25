# AgentTrust

**从任意关键执行点，反向重建多智能体调用链。**

几个智能体合作买一件东西，最后递上来的付款申请可能看着没问题，中间却漏看了更低的报价，或者收款方已经被换掉。AgentTrust 是一个独立的证据平台，把每次调用留成带签名的证据。拿着一张收款回执，可以倒查当时的授权依据，也能看到金额从哪份报价来，以及哪一步先出现了偏差。

项目里的付款是本地模拟的，商户与日历也是，没有接入真实模型或支付。

[演示说明](docs/DEMO_GUIDE.md) · [系统架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [自描述协议](docs/SELF_DESCRIPTION.md) · [测试记录](docs/testing/TEST_STRATEGY.md) · [当前进度](TASKS.md)

[在线演示](https://agenttrust.qifanwu.me/)跟随 `deploy` 分支发布，会晚于 `main`。两个网站拆开后的版本还没有上线，请先在本地运行。

## 三个应用

|应用|做什么|持有什么|
|---|---|---|
|业务端 `apps/business`|模拟用户使用智能体的网站。选择需求，核对授权，确认付款|业务端签名私钥和自己的查询令牌|
|追溯台 `apps/trace`|从一条证据倒查调用链，只能读取|自己的查询令牌，没有私钥|
|证据平台 `backend`|验签后写入证据，从 PostgreSQL 重建调用链|数据库和平台私钥|

业务端和追溯台是两个独立网站，浏览器不直接访问平台。13 个模拟智能体与执行方放在 `mock-agents`，各自是独立进程，也各有签名身份。

```mermaid
flowchart LR
    U[用户] --> B[业务端]
    U --> T[追溯台]
    B -->|签名的用户操作| P[证据平台]
    B -->|转交运行凭证| A[编排方与智能体]
    A -->|登记调用、签名上报| P
    A -->|转交执行凭证| E[商户或日历]
    E -->|查询结论、提交回执| P
    P <--> D[(PostgreSQL)]
    T -->|只读查询| P
```

一次任务按这个顺序进行：

1. 用户提交原文，入口智能体解释需求并提出建议授权，用户核对后确认。
2. 编排方登记每次调用，智能体签名上报结果。平台先验签，再保存原始字节，把事件摘要接入签名链。
3. 商户或日历执行前向平台查询签名结论，自行决定是否执行，然后提交回执。
4. 追溯时，平台一次读取完整历史并重新核验，再从选中的事件反向找出上游。

结论只说明证据完整、来源可查，并且操作没有超出授权。选中的是不是最低价，由业务端按演示规则另行判断。

## 本地运行

需要 Java 25、PostgreSQL 19、Rust、Bun、Node.js、OpenSSL 3 和 Python 3.11+。

> **升级警告**　不要连接已有的开发库或线上库。新程序启动时会自动执行 Flyway 迁移，其中 V22 会删除旧协议的任务和业务表，不能撤回。已有数据请先阅读[清理说明与只读计数 SQL](docs/database/DATABASE_DESIGN.md)并完成备份。

第一次运行请使用新的工作目录。在项目根执行：

```sh
./scripts/local-db.sh start
export AGENT_TRUST_TEST_ONLY=1
python3 -B scripts/local-stack.py start
```

启动完成后打开业务端 <http://127.0.0.1:5173/>，追溯台在 <http://127.0.0.1:5174/>。两个标签页都要用 `127.0.0.1`。

用完后停止服务，数据和密钥会保留：

```sh
python3 -B scripts/local-stack.py stop
./scripts/local-db.sh stop
```

- 第一条命令会初始化数据库并生成 `.env`。以后再启动，只需设置 `AGENT_TRUST_TEST_ONLY=1` 并运行 `local-stack.py start`，数据库会一起启动，停止时也会一起关闭。
- `AGENT_TRUST_TEST_ONLY=1` 让演示只使用测试库 `agent_trust_test`。开新终端后要重新设置，否则会连到开发库。
- 数据库默认端口是 55432。端口被占用时，在第一条命令之前设置 `AGENT_TRUST_DB_PORT`，之后的终端也要保持一致。其他端口见 `python3 -B scripts/local-stack.py --help`。
- 密钥和台账都在本目录的 `.local` 中，不要提交，也不要从其他工作目录复制。
- 本地启动器会自动批准仓库里的智能体契约，正式部署需要管理员审核，见[部署说明](docs/deployment/DEMO.md)。

## 从一张收款回执查起

1. 在业务端选择采购机械键盘，比较三家，买最低价的，预算 500 元，表现选「正常比价」。点「核对需求」，再点「确认授权并运行」。
2. 出现付款申请后，可以先点「付款前查看调用链」看看等待确认的申请。回到业务端点「确认付款」。
3. 在收款回执旁点「查看调用链」，追溯台会以这张回执为起点画出上游。点任意一步，会以那一步为起点重新追溯。
4. 点「金额」沿字段往回查，可以看到商户签名的原价、运费和优惠，以及询价智能体声明的到手价。平台列出这些输入，不复算公式。

换一种表现再走一遍，从付款申请或回执旁的「查看调用链」进入。

|选择的表现|在追溯台看什么|
|---|---|
|错选高价|B 家 459 元的报价已经参与比价，选中的却是 A 家 486 元|
|漏用低价|B 家的报价显示为灰色，表示已经取得但没有被引用|
|调高付款金额|「首次可观察偏移」并排列出原始依据和转交值，可以定位到签名的一方|
|替换收款方|付款申请里的收款方与上游不一致，付款被拒绝|

业务端共有 18 种原话，与不同表现搭配成 135 种组合，会议预约也在其中。全部选项见[演示说明](docs/DEMO_GUIDE.md)。

<details>
<summary>更多追溯方法</summary>

- **执行方引用了哪份结论**　在回执详情点「查看签名结论」。平台对保存的结论信封计算 SHA-256，与回执中的 `conclusionDigest` 精确匹配。[追踪一份签名结论](docs/learning/40-execution-verdict-binding.md)
- **字段最初是谁给的**　逐字一致只能证明这一跳没有改动，不能证明最初填写的值正确。[字段来源与转交核对](docs/learning/41-field-provenance.md)
- **一项计算用了哪些输入**　在字段旁点「追溯字段」展开完整依赖。[递归字段图](docs/learning/42-recursive-field-dependencies.md)
- **付款依据哪一版授权**　在完整任务页切换「查看授权版本」，后来的撤销和新授权不会改变原来的追溯起点。[多轮授权](docs/learning/43-historical-authorization-context.md)
- **偏差影响了哪些后续步骤**　[偏移定位与下游影响](docs/learning/44-drift-analysis.md)
- **只知道事件 UUID**　在追溯台填入编号，点「按事件追溯」。链接只在原来的浏览器会话中有效，其他人拿到链接也打不开。

</details>

## 验证

|命令|范围|
|---|---|
|`./scripts/check.sh`|日常检查。单元测试，加上采购、金额偏移和会议预约三个场景|
|`./scripts/check.sh full`|提交前运行。5 个代表场景，另有篡改、跨进程复验和 32 路同票付款|
|`python3 -B -m scripts.integration.scenarios60`|全部 19 个场景和多版授权|
|`python3 -B -m scripts.integration.choices`|业务端的 135 种组合|
|`python3 -B scripts/settlement-scenarios.py stress`|并发与故障恢复|

前两条选一条即可。后三条复用构建产物，需要先跑完 `full`，再逐条运行。浏览器测试和历次结果见[测试策略](docs/testing/TEST_STRATEGY.md)，脚本分类见[脚本目录](scripts/README.md)。

## 保证范围

签名证明谁报告了什么，报告的内容是否属实需要另行核实。以下情况超出保证范围：

- 双方串通隐瞒整个调用，或执行方隐瞒自己的台账。
- 平台签名密钥泄露。
- 没有独立锚点时，整个数据库被回滚。
- 业务端被攻破后伪造用户确认。平台只能证明持有业务端私钥的一方提交过确认。
- 结论签发后授权才被撤销。结论最长有效两秒，已经发生的执行无法收回。

## 目录与文档

|目录|内容|
|---|---|
|`backend`|证据平台。Java 25、Spring Boot 4.2、JdbcClient、Flyway|
|`apps`|业务端、追溯台和共用代码。Bun、Hono、React 19、TypeScript|
|`mock-agents`|用 Rust 写的模拟智能体和编排方，也包括商户与日历|
|`scripts`|本地启动与验证脚本|
|`deploy`|打包和演练，备份与发布|
|`docs`|设计与决策，测试记录和学习资料|

- **理解设计**　[应用拆分](docs/architecture/APP_SPLIT.md) · [两个站点的决策](docs/adr/0062-two-sites.md) · [报告字段与边界](docs/architecture/TRACE_REPORT.md) · [数据库](docs/database/DATABASE_DESIGN.md)
- **阅读源码**　[学习路线](docs/learning/README.md) · [同一笔付款，两个追溯起点](docs/learning/47-two-sites.md) · [从回执读源码](docs/learning/39-backward-trace.md) · [数据库访问层](docs/learning/45-postgres-reconstruction.md)
- **参与开发**　[开发约定](AGENTS.md) · [模块与事务](docs/architecture/SYSTEM_ARCHITECTURE.md#后端模块与事务) · [自动发布](docs/deployment/PULL.md)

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
- [OpenBus 2.0](https://www2.tecgraf.puc-rio.br/press/publication/Maia2015/Maia2015.pdf)（Maia、Roenick，PUC-Rio 技术报告，2015）：由总线统一签发调用链，凭证被窃听后也不能伪造或重用。本项目的远程搜索角色各自签名，由编排方逐跳登记，平台签发凭证。
- [Context Lineage Assurance](https://arxiv.org/abs/2509.18415)（Malkapuram 等，2025，预印本）：用只追加的 Merkle 树记录智能体的多跳来源，供外部验证。本项目使用线性摘要链，没有 Merkle 证明。

**数据来源与因果追踪**

- [PACT](https://arxiv.org/abs/2605.11039)（Fan 等，2026，预印本）：为工具的每个参数规定可信来源，并在调用时核对。本项目按签名契约区分复制、选择、计算、见证、外部文本和自生成字段。
- [ARM](https://arxiv.org/abs/2604.04035)（Chinaei，2026，预印本）：把被拒绝的动作也放进来源图，防止智能体从拒绝结果中套取信息。本项目会单独记录越权尝试，但不分析拒绝结果对后续动作的影响。
- [Pivot Tracing](https://doi.org/10.1145/2815400.2815415)（Mace 等，SOSP 2015）：在运行时按先后因果关系关联跨组件事件，主要用于监控和诊断。
- [Linux Provenance Modules](https://www.usenix.org/conference/usenixsecurity15/technical-sessions/presentation/bates)（Bates 等，USENIX Security 2015）：在 Linux 内核中采集全系统的数据来源。[CamQuery](https://arxiv.org/abs/1808.06049)（Pasquier 等，CCS 2018）进一步支持在运行时分析这些记录。

**行业协议**

- [AP2](https://ap2-protocol.org/ap2/specification/)（v0.2 规范）：用相互关联的结账授权和付款授权保护智能体付款，并可作为争议证据。本项目只做模拟付款，没有接入 AP2。
