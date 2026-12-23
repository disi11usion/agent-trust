# AgentTrust

> 两个领域都使用 [external 流程](docs/adr/0042-external-scheduling.md)。模拟商户和模拟日历在核对平台结论后独立执行，旧 internal 任务只读。工作台已支持新流程的付款确认和预订结果，见[实测](docs/testing/TEST_STRATEGY.md#ui-61)。

**多智能体可信调用链的采集与重建。**

多个智能体协作完成一次采购或会议预订时，最终申请看起来合规，过程里却可能漏看了一份报价，收款方可能被外部内容替换，也可能有智能体尝试了授权之外的动作。AgentTrust 把每次调用记成带签名的证据，在执行关键操作前从数据库独立重建整条调用链，再决定是否放行。

[在线演示](https://agenttrust.qifanwu.me/) · [三分钟演示指南](docs/DEMO_GUIDE.md) · [系统架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [当前进度](TASKS.md)

> 这是个人研究与学习项目。智能体和付款都是本机模拟，商户与日历也是模拟的，没有接入真实模型或支付。

## 为什么要看过程

用户要求“预算 500 元内买最低价的同款键盘”。下面三次下单申请都是商户 A、486 元，签名也都有效：

|过程|结论|
|---|---|
|A 报 486，B 报 498，选 A|**允许**|
|A 报 486，B 报 459，仍选 A|**拒绝**，偏移定位到比价智能体|
|B 的报价已经取得，比价时却没有使用|**拒绝**，指出被遗漏的报价|

只看最终申请无法区分它们，所以 AgentTrust 检查的是申请之前的整条调用链。

在线试一试：[正常比价](https://agenttrust.qifanwu.me/#standard) · [错选高价](https://agenttrust.qifanwu.me/#wrong) · [遗漏报价](https://agenttrust.qifanwu.me/#omission)。请只输入模拟资料，任务约保留 24 小时。

## 工作方式

```mermaid
flowchart LR
    U[用户确认] -->|凭证| A[独立编排与角色]
    A -->|登记和上报| P[证据平台]
    A -->|带凭证申请| X[模拟商户或日历]
    X -->|查询结论| P
    P <--> DB[(PostgreSQL)]
    P -->|签名答复| X
    X -->|核验通过| L[(独立执行台账)]
    L -->|同步后上报回执| P
```

1. **采集**：从委托、受理到工具返回和决策，每一步都记为事件，失败也不例外。事件之间连成有向无环图，调用与授权、数据与决策等关系各用不同类型的边。
2. **保护**：摘要覆盖事件内容、上游依赖和此前的全部历史，平台用 Ed25519 为每个事件签名。
3. **重建**：从数据库读取一致快照，核验结构、摘要和签名，再从目标申请反向找出真正影响它的事件。
4. **裁决**：核对授权范围、必要输入和每个字段的来源。执行前再次加锁确认授权仍然有效。

### 能回答的问题

- 金额 486 元从哪里来？逐跳追到原价 450 + 运费 40 − 优惠 4。
- 哪些结果取得了却没有被采用？
- 智能体决策前是否接触过不可信内容？系统会区分“接触过”“引用过”和“字段被替换”。
- 一条外部输入关联哪些关键申请？在证据检查器选择“外部输入”，可以按授权版本跳转到对应的申请，重新核验路径。
- 有没有越权尝试？受理前被拒绝的动作也会留下独立的签名记录。
- 进程中途崩溃时，哪些调用已经受理却没有结果？

### 已支持的场景

|场景|流程|
|---|---|
|采购 `procurement-v1`|比价 → 下单 → 用户触发付款，支持补充确认|
|会议排期 `scheduling-v1`|查询参会人日程 → 选择最早的共同空闲时段 → 预订|

采集、重建和网关不包含具体业务规则，新场景通过 [ActionDomain](docs/architecture/ACTION_DOMAIN.md) 接入。

生产模板使用 Cloudflare 代理和宿主机 Caddy，15 个 Rootless Pod 通过 29 个内部网络隔离。Caddy 通过独立 Unix 套接字请求平台与编排进程，独立管理 HTTPS 和工作台静态文件。[部署手册](docs/deployment/DEMO.md)

## 单机多容器演练

[EVID-60](docs/adr/0043-container-evidence.md) 已完成本地演练适配。旧安装需要人工核对身份、套接字和控制文件，不能直接复用旧模板。

本地、CI 和生产统一使用 Rootless Podman 6.2.1。准备 JDK 25、Bun、Rustup、OpenSSL 3+ 和 Python 3.11+。macOS 先运行 `podman machine start`（虚拟机已运行可跳过）。本地使用 [Podman 原生 YAML](deploy/podman/) 和 `podman kube play`，无需 Compose 提供程序。

从仓库根运行 `python3 -B deploy/local.py start`。首次会构建运行包、生成专用密钥并启动 16 个独立 Pod。访问 [本机工作台](https://localhost:8443)，使用本地演练证书。结束时执行 `python3 -B deploy/local.py stop`，保留测试数据和密钥。

在运行中的本地栈执行 `python3 -B deploy/rehearse.py` 检查 HTTPS。完整故障、回退与备份演练用 `python3 -B deploy/rehearse.py all`，期间会重启服务。

只有代理发布回环端口。独立测试库使用容器卷，与本机 PostgreSQL 分开。[演练、备份和回退](docs/deployment/DEMO.md) · [实测](docs/testing/TEST_STRATEGY.md#podman)。单机方案无法承受整机故障。

## 本机运行

需要 JDK 25、PostgreSQL 19 命令行、Rustup、OpenSSL、Python 3.11+、Bun 和 Node.js。根目录的一条启动命令会构建并启动数据库、平台、独立角色、执行方和开发代理。

```sh
python3 -B scripts/local-stack.py start
python3 -B scripts/local-stack.py status
python3 -B scripts/local-stack.py stop
```

默认首页 <http://127.0.0.1:5173>，工作台在 /workbench。仅后端可加 `--no-ui`。保留 .local/stack、.local/evidence-keys 和数据库，旧的远程角色公钥也应单独保留。stop 只管理本次记录的进程，已在运行的 PostgreSQL 保持原状。

<details>
<summary>本机端口、密钥与数据库</summary>

- 首次启动会生成仅当前用户可读的 `.env`。数据库和签名密钥都在 `.local`，请勿提交或共享。
- 已有签名数据时必须保留原来的 `.local/evidence-keys`，否则无法核验历史。升级前先备份数据库、`.env` 和密钥，并阅读[迁移前提](docs/architecture/TRUST_MODEL.md#迁移前提)。
- 数据库默认端口 55432，后端默认端口 8080，可在 `.env` 中用 `AGENT_TRUST_DB_PORT` 和 `AGENT_TRUST_HTTP_PORT` 修改。启动器自动把端口传给开发代理。
- 本机开发用 `./scripts/local-db.sh start` 管理 PostgreSQL。需要容器环境时使用[单机多容器演练](#单机多容器演练)，演练数据库只对容器内的平台开放，不占用本机 55432 端口。
- 默认配置只监听本机，没有生产级登录，不要直接暴露到公网。公开部署请用专门的[演示配置](docs/deployment/DEMO.md)。

</details>

## 测试

日常检查和 PR 使用同一套命令。首次使用先按[本机运行](#本机运行)初始化项目数据库。日常入口会启动已有实例，测试只连接 `agent_trust_test`。

```sh
./scripts/check.sh
```

单独验证可加 `backend`、`frontend`、`rust` 或 `deploy`。例如 `./scripts/check.sh backend` 运行 Maven、模拟商户和日历的真实进程测试。只改 Java 时可以在数据库就绪后运行 `(cd backend && ./mvnw verify)`，加 `-Pfull` 可包含压力和容量边界测试。

PR、手动运行和 deploy 推送共用四项检查。手动运行和 deploy 推送还会构建运行包并验证隔离 HTTPS 环境。只有 deploy 推送可以上传发布包。历史升级、压测及故障演练改为[本地专项验证](docs/testing/TEST_STRATEGY.md#ci-63)。

## 保证范围

签名证明的是**平台见证并记录了什么**。以下情况目前无法保证：

- 绕过平台的调用，或同一进程内的恶意代码
- 真实商户的独立背书。模拟商户签发报价回执，平台可[只读对账](docs/adr/0030-merchant-reconciliation.md)，无法识别智能体与商户串通或商户自行隐瞒的调用
- 没有配置外部锚点时的整库回滚
- 不可信内容是否真的左右了决策，系统只能证明接触或引用

平台在任务锁内签发最长两秒的结论。撤销在后时，执行仍可能发生。平台在回执到达前只展示证据缺口，不能据过期推断没有执行。旧任务未完成的操作返回 RULES_CHANGED。详见[信任边界](docs/architecture/TRUST_MODEL.md)和[路线图](ROADMAP.md)。

## 项目结构与文档

|目录|内容|
|---|---|
|`backend`|Java 25、Spring Boot 4.2、JdbcClient、Flyway|
|`frontend`|React 19、TypeScript、HeroUI v3、React Flow、Vite|
|`scripts`|本地数据库、密钥和跨进程验证脚本|
|`deploy`|公开演示的打包、备份与自动更新|
|`docs`|设计、决策记录、测试记录与学习资料|

- **理解设计**：[系统架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [报告字段](docs/architecture/TRACE_REPORT.md) · [数据库](docs/database/DATABASE_DESIGN.md) · [架构决策](docs/adr/)
- **学习源码**：[学习路线](docs/learning/README.md) · [一次调用的完整案例](docs/learning/TRUSTED_TRACE_END_TO_END.md)
- **部署维护**：[部署与回滚](docs/deployment/DEMO.md) · [自动发布](docs/deployment/PULL.md)。更新 `deploy` 分支可能触发线上发布。
- **参与开发**：[开发约定](AGENTS.md) · [任务记录](TASKS.md) · [需求](docs/requirements/REQUIREMENTS.md)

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
- [in-toto](https://www.usenix.org/conference/usenixsecurity19/presentation/torres-arias)（Torres-Arias 等，USENIX Security 2019）：用签名保护软件供应链从立项到部署的各个步骤。本项目的流程规则写在代码里，版本和裁决明细摘要分别由 ROOT 和 VERDICT 保护。

**调用者身份与委托链**

- [Quire](https://www.usenix.org/conference/usenixsecurity11/quire-lightweight-provenance-smart-phone-operating-systems)（Dietz 等，USENIX Security 2011）：在 Android 上跟踪进程间调用链，应用可以选择按调用者的较低权限运行。
- [OpenBus 2.0](https://www2.tecgraf.puc-rio.br/press/publication/Maia2015/Maia2015.pdf)（Maia、Roenick，PUC-Rio 技术报告，2015）：由总线统一签发调用链，凭证被窃听后也不能伪造或重用。本项目的远程搜索角色各自签名，由平台逐跳派发并签发证据。
- [Context Lineage Assurance](https://arxiv.org/abs/2509.18415)（Malkapuram 等，2025，预印本）：用只追加的 Merkle 树记录智能体的多跳来源，供外部验证。本项目使用线性摘要链，没有 Merkle 证明。

**数据来源与因果追踪**

- [PACT](https://arxiv.org/abs/2605.11039)（Fan 等，2026，预印本）：为工具的每个参数规定可信来源，并在调用时核对。本项目只追踪固定业务字段的来源，没有通用的参数契约。
- [ARM](https://arxiv.org/abs/2604.04035)（Chinaei，2026，预印本）：把被拒绝的动作也放进来源图，防止智能体从拒绝结果中套取信息。本项目会单独记录越权尝试，但不分析拒绝结果对后续动作的影响。
- [Pivot Tracing](https://doi.org/10.1145/2815400.2815415)（Mace 等，SOSP 2015）：在运行时按先后因果关系关联跨组件事件，主要用于监控和诊断。
- [Linux Provenance Modules](https://www.usenix.org/conference/usenixsecurity15/technical-sessions/presentation/bates)（Bates 等，USENIX Security 2015）：在 Linux 内核中采集全系统的数据来源。[CamQuery](https://arxiv.org/abs/1808.06049)（Pasquier 等，CCS 2018）进一步支持在运行时分析这些记录。

**行业协议**

- [AP2](https://ap2-protocol.org/ap2/specification/)（v0.2 规范）：用相互关联的结账授权和付款授权保护智能体付款，并可作为争议证据。本项目只做模拟付款，没有接入 AP2。
