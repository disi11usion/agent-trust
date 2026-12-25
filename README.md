# AgentTrust

**从任意关键执行点，反向重建多智能体调用链。** AgentTrust 是协议 60 的独立证据平台。 用户提交原文，入口智能体解释需求并提出建议授权。用户确认后，编排方登记调用，智能体上报结果，执行方查询签名结论、自行决定执行并交回执。工作台从 PostgreSQL 重建证据。所有操作都在本地模拟。

> **升级警告**　Flyway V22 会删除旧任务与平台内旧业务表。新程序启动会自动迁移。请先阅读[清理说明与只读计数 SQL](docs/database/DATABASE_DESIGN.md)，确认数据库和备份。不要直接把本分支接到已有开发库或线上库。

[自描述设计](docs/SELF_DESCRIPTION.md) · [工作台演示](docs/DEMO_GUIDE.md) · [架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [实测](docs/testing/TEST_STRATEGY.md) · [任务](TASKS.md)

后端按证据采集与追溯职责组织。阅读入口见[模块与事务](docs/architecture/SYSTEM_ARCHITECTURE.md#后端模块与事务)，[数据库访问规范和实测计划](docs/database/DATABASE_DESIGN.md#数据库访问与查询计划)与[从一张回执读懂数据库访问层](docs/learning/45-postgres-reconstruction.md)。

## 从执行回执开始演示

1. 启动下方本地测试栈，打开业务端，选择采购机械键盘、三家、买最低价的、500 元和正常比价，点「核对需求」查看入口声明，确认授权并运行，收到付款申请后确认付款。
2. 付款前可点「付款前查看调用链」定位申请。付款后可从收款回执进入，或在结果中点「查看全部证据」，在追溯台的「关键执行点」找到商户的收款回执，点击「反向追溯」。平台按事件定位任务，核对所有者，从 PostgreSQL 一次读取并复验完整历史。图中箭头从上游指向下游。
3. 点比价节点查看使用和选中的来源。展开同次调用可检查登记、接收方、签名上报及摘要。切到接单回执，再打开「旁支证据」，后续付款只属于旁支。「辅助证据」列出相关确认和其他查询。
4. 可从任务图右侧或完整事件进入追溯。复制链接后，保留同一所有者会话即可刷新或在平台重启后重开。只知道事件 UUID 时，在任务历史上方输入并点「按事件追溯」，或打开 `/workbench?event=<事件UUID>`。图上短序号只在任务内有效。

**同一次调用查询过多次，执行方引用了哪一份？** 在收款回执详情点「查看签名结论」，展开「结论摘要与标识」。平台对保存的完整签名结论信封计算 SHA-256，与回执里的 conclusionDigest 精确匹配。图中的两个「执行依据」分别指向接单和收款回执。可以从结论跳回引用它的回执，也能查看同一申请的其他查询。可信结论本身不能证明执行已经发生。

**字段逐字一致，最初是谁给的？** 从收款回执查看「收款方」，点「签名调用」可定位编排方第一次提供这个参数的登记。再从「金额」跳到询价结果，比较商品原价的商户签名见证和到手价的计算声明。「返回起点」回到同一张回执。逐字复制只能证明本跳一致，不能替调用方证明最初填写的收款方正确。

**一项计算用了哪些输入？** 在付款回执的「金额」旁点「追溯字段」，选择询价结果里的计算声明，展开原价、运费、优惠及各自的工具见证。换到正常排期的「开始」字段，可查看多份忙碌时段和本次调用参数。点击字段节点查看依据，复制链接可以恢复原执行点、根字段和当前节点。平台列出签名声明与证据缺口，不复算公式。

**同一任务改过多次要求，付款依据哪一版？** 在任务证据页切换「查看授权版本」，旧版只读。从收款回执进入反向追溯，核对当时的请求原文、声明、授权、再次确认和签名结论。展开「授权历史」查看后来发生的撤销、补充要求与新授权。点时间线中的证据只切换详情，原追溯起点保持不变。

**金额最早在哪里变了？** 在工作台选择「调高付款金额」并运行，从付款申请进入反向追溯，展开「首次可观察偏移」。并排核对原始依据、转交值和结果值，点击「定位首次偏移」或「调用登记」查看签名主体。进入「查看字段依赖」，再切到币种，比较不同字段的分析范围。切换到「错选高价」可看到，演示判断和字段偏移互相独立。

[偏移定位与下游影响](docs/learning/44-drift-analysis.md) · [多轮授权演示](docs/learning/43-historical-authorization-context.md) · [递归字段图演示](docs/learning/42-recursive-field-dependencies.md) · [字段来源与转交核对](docs/learning/41-field-provenance.md) · [追踪一份签名结论](docs/learning/40-execution-verdict-binding.md) · [报告字段与边界](docs/architecture/TRACE_REPORT.md) · [从回执读源码](docs/learning/39-backward-trace.md)

## 一份可信申请能说明什么

正常比价、错选高价、漏用更低报价三次都选 A 家 486 元，也都可能得到可信结论。证据链平台的调用链追溯结论只说明证据完整、来源可查、操作在授权范围内，不评价业务。是否买到最低价由演示页面另行判断。转交时修改金额或收款方会产生字段偏移，付款必须绑定具体申请再次确认。

- 平台逐字保存原文，入口负责声明目标、计划、关键字段与建议授权。计划差异仅供查阅。
- 自描述和每份上报都先验原始字节签名。契约摘要由管理员批准，授权冻结当时所有有效契约。
- 事后可查看已确认的失败、未引用结果、候选与字段来源。计算字段只列输入，外部文本标明风险。
- 平台唯一主动网络操作是向管理员配置的执行方读取签名回执清单。对账故障不影响已签结论。

## 本地运行

已有测试集群在项目根运行以下命令，端口按本地配置填写。业务端和追溯台分别运行在 5173 和 5174。两个标签页都使用 127.0.0.1。先在业务端创建任务，再从回执打开追溯台。只关闭本次启动的服务。

```sh
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432
python3 -B scripts/local-stack.py start
# http://127.0.0.1:5173/
# http://127.0.0.1:5174/
python3 -B scripts/local-stack.py stop
```

### 新工作目录

使用 Java 25、PostgreSQL 19、Rust、Bun、Node、OpenSSL 3 和 Python 3.11+。首次初始化仅在空的独立工作目录中执行，检查端口后使用下方命令。启动器随后使用独立测试库，前端默认在 http://127.0.0.1:5173/ ，追溯台在 http://127.0.0.1:5174/ 。已有测试集群请直接按[全量回归步骤](docs/testing/TEST_STRATEGY.md)在启动数据库前设置 AGENT_TRUST_TEST_ONLY=1，沿用该集群的实际端口。

```sh
export AGENT_TRUST_DB_PORT=55433
./scripts/local-db.sh start
export AGENT_TRUST_TEST_ONLY=1
python3 -B scripts/local-stack.py start
python3 -B scripts/local-stack.py status
python3 -B scripts/local-stack.py stop
./scripts/local-db.sh stop
```

数据库、平台密钥、角色密钥与台账位于本工作目录。禁止复制其他工作目录的凭据。只在本地开发启动器中自动批准仓库契约。管理员配置见[部署注意事项](docs/deployment/DEMO.md)。

## 验证

[脚本目录](scripts/README.md)按用途分类。日常运行 `./scripts/check.sh`，检查单测和本地模拟采购、金额偏移、会议排期。提交前用 `./scripts/check.sh full` 覆盖 5 个代表场景、未知任务、跨进程复验、篡改和 32 路同票付款。两者选一即可。

页面提供 18 种原话和 135 种组合，详见[选择与表现](docs/DEMO_GUIDE.md)。用 `python3 -B -m scripts.integration.choices` 逐项运行。

需要逐项核对全部 19 个场景和多版授权时，运行 `python3 -B -m scripts.integration.scenarios60`。涉及并发和恢复时，在 full 后补跑 `python3 -B scripts/settlement-scenarios.py stress`。浏览器测试和独立专项见[测试策略](docs/testing/TEST_STRATEGY.md)。所有者凭据只用于本地模拟会话。

签名证明谁报告了什么。双方串通隐瞒整个调用、执行方隐瞒独立台账、平台签名密钥泄露都超出保证范围。没有独立锚点时不能发现整库回滚。结论最长有效两秒，后续撤销无法消除已经发生的执行。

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
