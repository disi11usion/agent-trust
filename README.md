# AgentTrust

## Phase 8 第一批 · 本地复验

在工作台选择「仅查询和比价」再尝试越权付款，查看独立拒绝记录。默认三家采购可选「同价比价与外部文本」「无关旁支接触外部文本」「外部收款方」和「搜索失败后重试」。风险提示可定位到来源、决策和申请。展开「任务工具调用记录」查看全任务尝试。付款申请须另行触发模拟执行。

本次增加 V11，未部署。参见[交接报告与四个案例](docs/PHASE8.md)、[测试记录](docs/testing/TEST_STRATEGY.md#phase-8)和[学习路线](docs/learning/README.md)。

**多智能体可信调用链采集与重建**

只给一个事件 ID、合法访问主体、数据库里的证据和受信公钥，能否独立恢复：用户确认了什么范围、每次调用收到了什么输入、最终采用了哪些数据、哪些旁支没有被采用？AgentTrust 在本地用确定性的模拟智能体回答这个问题，并在副作用发生前用重建结果做裁决。

[三分钟演示](docs/DEMO_GUIDE.md) · [系统架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [领域插件](docs/architecture/ACTION_DOMAIN.md) · [报告契约](docs/architecture/TRACE_REPORT.md) · [信任边界](docs/architecture/TRUST_MODEL.md) · [源码学习路线](docs/learning/README.md) · [实测记录](docs/testing/TEST_STRATEGY.md)

## 公开演示

[在线工作台](https://agenttrust.qifanwu.me/) · [正常比价](https://agenttrust.qifanwu.me/#standard) · [错选高价](https://agenttrust.qifanwu.me/#wrong) · [遗漏报价](https://agenttrust.qifanwu.me/#omission)

[部署与回滚手册](docs/deployment/DEMO.md) · [deployment 自动发布](docs/deployment/PULL.md) · [隔离设计](docs/adr/0019-public-demo.md) · [本机演练](docs/learning/23-public-demo.md)

专用 demo 配置支持同源 HTTPS 工作台、完整 Java 后端、独立 PostgreSQL 19 和每分钟过期清理。只输入模拟资料，按任务创建时间保留约 24 小时。静态展示页仅提供案例预选，实际结果由运行后的 TraceReport 给出。开发模式仍只用于本机。

## 追溯工作台

新建任务时，修改商户数量或参会人，右侧的调用链预览随配置更新。点选节点可查看角色职责。预览只展示预期流程，不写入证据。确认运行后，从「核验结果」「参数来源」「事件详情」检查后端报告。历史列表超过三条时可按请求或任务编号搜索。

通过顶部月亮按钮切换至石墨主题，太阳按钮切回浅色。首次访问默认蓝白浅色。蓝色表示操作或当前选择，绿色表示通过或完成，黄色提示待确认或未采用的旁支，红色标出拒绝和异常。浏览器仅用 `agenttrust.theme` 保存主题偏好，禁用本地存储时仍可在当前页面切换。

设计约定及本地技能的来源见[项目设计技能](.agents/skills/README.md)。前端运行不依赖技能目录。

## Phase 6 · 增量验签和独立锚点

默认每次重读全图、重算摘要并核验下界，只复用已验证且消息、签名和密钥完全相同的连续前缀。用 `--agenttrust.verification=FULL` 启用全量对照。见[真实库测量](docs/testing/TEST_STRATEGY.md#verify-25)。

[独立锚点发布器](docs/architecture/ANCHOR_PUBLISHER.md)由单独的仅公钥进程运行，默认关闭。需要显式提供初始清单和独立保护目录。只读重建不推进锚点。根目录执行 `python3 scripts/anchor-test.py` 在测试库临时 schema 验证竞争、定时发布、回退检测与网关拒绝。

## Phase 5 · 崩溃与恢复实验

[PERF-22 性能记录](docs/testing/TEST_STRATEGY.md#perf-22)分开测量调用深度、节点数、历史长度与锁竞争。[TRUST-23](docs/architecture/TRUST_MODEL.md#trust-23--可选历史下界)支持显式配置库外历史下界和保留旧公钥。[AI-24](docs/architecture/AI_INTEGRATION.md)仅提供持有者显式触发的 Spring AI 本地 Mock 复核建议，默认业务链路不调用模型。

[RECOVERY-21](docs/adr/0013-confirmation-recovery.md) 支持同一主体、任务、版本和模拟输入下的确认重试。向 `POST /api/tasks/{id}/recover` 提交原确认请求体即可显式恢复。任务仍被占用时返回 409。只会重跑已知可重试的本地模拟，付款仍需单独触发。[动手复验](docs/learning/17-confirmation-recovery.md)

[RECOVERY-20](docs/testing/TEST_STRATEGY.md#recovery-20) 为每次智能体受理和重试独立保存签名开始记录。持有者可用 `GET /api/tasks/{id}/calls` 查询未完成、已完成和失败的尝试。两家商户的查询中断后，主链只剩 ROOT，仍可从独立记录核实规划和两次查询已受理。没有已提交结果时，不能推断工具执行情况，也不会自动续跑。见[调用开始实验](docs/learning/16-call-starts.md)。

[RECOVERY-19](docs/testing/TEST_STRATEGY.md#recovery-19) 验证了模拟付款提交前中断后须重新裁决，提交后响应丢失可重放原回执。付款智能体完成申请和网关实际执行分别核对，见[源码实验](docs/learning/15-crash-recovery.md)。

## Phase 4 · 可信证据采集与重建

从[完整调用学习案例](docs/learning/TRUSTED_TRACE_END_TO_END.md)入手，按[实验 A～J](docs/testing/TEST_STRATEGY.md#phase-4)复验。报告区分密码学完整性、结构合法性、必要输入和字段一致性。历史重算、落库裁决、当前授权和执行台账分别展示。

在工作台选择会议排期，输入 ann、bob、cai 和 30 分钟。正常排期可以从开始时间点到三份日历原文。遗漏 cai 会看到签名有效、决策缺输入和时段冲突。选择无共同空闲时段会留下可重建的 `FAILURE`，没有预订申请或裁决。只有当前报告核实执行后才显示已预订或已付款。

升级前阅读 [V4 范围预检与 V6 精度约束](docs/architecture/TRUST_MODEL.md#迁移前提)。所有工具和台账均为本机模拟。

## 一个例子

用户要求"预算 500 元内买最低价的同款键盘"。三笔下单申请金额都是 486 元，签名也都有效：

- A 报 486、B 报 498，选 A —— **允许**。
- A 报 486、B 报 459，仍选 A —— **拒绝**，首次偏移定位到比价智能体。
- 比价只看了 A 和 C，B 的报价已取得却未被采用 —— **拒绝**，报告指出被遗漏的报价。

只看最终请求分不出这三笔。AgentTrust 看的是请求的完整因果前缀。

## 工作方式

1. **采集**：用户确认范围后，每次委托、受理参数、工具返回和失败都记成一个事件。并行调用在虚拟线程上运行，由编排线程统一落库。
2. **保护**：事件之间用有类型的边（调用、授权、数据、决策、重试、重规划）连成 DAG。每个事件的摘要绑定内容与上游边，滚动摘要覆盖整段历史，平台用 Ed25519 为每个检查点签名。
3. **重建**：只读服务从 PostgreSQL 一致快照批量读取节点和边，验证结构、摘要和签名，从目标请求反向遍历得到祖先集合，其余为旁支。
4. **解释**：逐字段恢复来源，例如金额 = 原价 450 + 运费 40 − 优惠 4，每一跳都能点回原事件。
5. **裁决**：网关只根据重建结果判断，执行前重新加锁核对授权；放行后由领域写入本地台账，并签发结果事件。
6. **复验**：`python3 scripts/restart-test.py` 跨四个 JVM 重放，最后一个只持有公钥、使用只读连接。

签名只能证明平台见证过的字节。未观察到的调用、同进程恶意代码、外部身份、未被独立锚定的整库回滚和未提交的崩溃现场不在保证范围内，见[信任边界](docs/architecture/TRUST_MODEL.md)。

## 核心与领域

核心（evidence、trace、gateway、workflow）不认识任何业务。业务规则通过 [ActionDomain](docs/architecture/ACTION_DOMAIN.md) 接入：意图解析、完整性规则、字段血缘、请求策略，以及放行后如何写入副作用。每个任务在数据库里记录自己的领域标识，这个标识也签进每个检查点。

|领域|标识|做什么|状态|
|---|---|---|---|
|采购|`procurement-v1`|比价 → 下单 → 用户触发付款，支持补充确认|工作台、HTTP、E2E|
|会议排期|`scheduling-v1`|查询各参会人日程 → 选最早共同空闲时段 → 预订|工作台、HTTP、E2E，用来验证抽象|

全部为本机模拟，没有真实支付、模型或外部采集器。旧版签名任务保持只读；V4 迁移把意图和授权表改为领域中立，现有数据按原值回填，迁移前签名的历史仍可验证（见 [ADR 0008](docs/adr/0008-domain-neutral-gateway.md)）。

## 本机启动

需要 JDK 25、PostgreSQL 19 命令行工具、OpenSSL 和 POSIX shell，确认 `JAVA_HOME` 指向 JDK 25。首次运行 Maven Wrapper 需要访问 Maven Central。以下命令从仓库根目录开始：

```sh
./scripts/local-db.sh start
./scripts/init-keys.sh
cd backend
./mvnw verify
java -jar target/agent-trust-0.1.0-SNAPSHOT.jar
```

另开终端启动工作台（需要 Bun 和 Node.js，默认连接后端 8080 端口）：

```sh
cd frontend
bun install
bun run dev
```

打开 [追溯工作台](http://127.0.0.1:5173)，按[演示指南](docs/DEMO_GUIDE.md)选择模拟输入。健康检查：`curl -fsS http://127.0.0.1:8080/actuator/health`。停止时 Ctrl+C 结束服务，再运行 `./scripts/local-db.sh stop`，数据会保留。

<details>
<summary>本地数据与安全注意事项</summary>

- 脚本首次在根目录生成仅当前用户可读写的 `.env`，数据库位于 `.local/pgdata`，使用私有 Unix 套接字与 `127.0.0.1:55432`，TCP 使用 SCRAM。不要共享 `.local`，也不要把它加入版本库。
- 开发库 `agent_trust` 与测试库 `agent_trust_test` 由非超级用户 `agent_trust` 持有，脚本可重复运行，不会重置已有密码。换端口时先停服务和数据库，再在 `.env` 添加 `AGENT_TRUST_DB_PORT` 或 `AGENT_TRUST_HTTP_PORT`，同时调整 `frontend/vite.config.ts` 的代理。
- 已有签名的环境必须保留原始 `.local/evidence-keys`，不要提交或覆盖。首次运行新版本前备份数据库、`.env` 和密钥。
- 应用只监听回环地址，用本地持有者 Cookie 区分任务，没有生产认证，不能直接暴露到公网。

**Docker Compose 备选**（与本机脚本二选一）：复制 `.env.example` 为 `.env`，权限设为 600，填写两组不同的随机十六进制密码，执行 `docker compose up -d --wait postgres` 和 `./scripts/init-keys.sh`，再从上面的 `cd backend` 继续。停止用 `docker compose down`。本仓库只校验过 Compose 配置。

</details>

## 验证

```sh
(cd backend && ./mvnw verify)            # 单元与集成测试，只连接 agent_trust_test，含 Spotless 格式检查
python3 scripts/restart-test.py          # 跨 JVM 重建与仅公钥复验（仓库根目录）
python3 scripts/trust-test.py            # 隔离测试 schema 换钥、逻辑回滚与锚点复验（仓库根目录）
cd frontend && bun run build && bun run test && bun run test:e2e
```

技术栈：Java 25、Spring Boot 4.2（MVC、JdbcClient、Flyway）、PostgreSQL 19；React 19、HeroUI v3、React Flow、TanStack Query、Vite、Tailwind v4。遥测默认关闭，见 [OpenTelemetry](docs/architecture/OPENTELEMETRY.md)。

## 相关研究

以下论文影响了本项目对"成功之外还要检查什么"的思考。说明只限于能在代码或论文摘要中核实的内容。需要注意：这几篇论文的方法曾在早期实验阶段（提交 5fa9218）被直接借鉴实现，相应的分析代码已在 [ADR 0006](docs/adr/0006-trace-first.md) 中撤下，当时的对照见[历史研究映射](docs/architecture/RESEARCH_MAPPING.md)。下面描述的是现在代码里保留下来的部分。本项目没有在这些论文的基准上做任何实验，论文结论也不外推到这里。

- **Prefix Executability: Evaluating Tool-Using Agents Beyond Final Success** (2026) · [arXiv:2610.40444](https://arxiv.org/abs/2610.40444)
  论文提出逐个前缀检查工具调用序列是否仍然可执行，而不只看最终成功。本项目的对应做法是：每次重建只针对目标请求的因果前缀（`EvidenceGraph.prefix`、反向遍历的祖先集合），报告只由目标及其之前的事件构成（整段历史仍会一并验签）；评估给出按时间线排序的首次偏移事件。本项目不计算论文中的首错深度曲线等指标。

- **Task Success Is Not Enough: Side-effect-Aware Evaluation of Tool-Using Language Model Agents** (2026) · [arXiv:2610.34167](https://arxiv.org/abs/2610.34167)
  论文关注任务完成之外的越权副作用。本项目把"请求是否被授权"、"网关裁决"和"台账里实际写了什么"分开核对：`ExecutionCheck` 将每个已签请求与裁决行、签名结果和领域台账逐条配对，台账中没有对应请求的行报告为 `UNPAIRED_*` 缺口；仅查询的授权不包含下单动作，越权的下单尝试会被记录并拒绝。本项目没有运行 SABench。

- **Tracing Agentic Failure from the Flow of Success** (2026) · [arXiv:2607.12747](https://arxiv.org/abs/2607.12747)
  论文只用成功轨迹学习正常动态，再标出失败轨迹中偏离的步骤。早期实验曾以成功样本的离散特征做对照，那部分已撤下；当前代码没有任何基于成功轨迹的学习或对照，所有判断都是确定性规则。

- **VerifyMAS: Hypothesis Verification for Failure Attribution in LLM-based Multi-Agent Systems** (2026) · [arXiv:2605.17467](https://arxiv.org/abs/2605.17467)
  论文先在完整轨迹上验证失败假设，再定位责任智能体。本项目沿用"先确认异常，再定位来源"的顺序：先验签并核对领域完整性（例如已取得却未采用的报价），得到带预期值和实际值的发现，再在目标因果子图中按事件序号给出首个偏移事件；不训练验证器，缺少证据时不推测责任。

## 更多文档

[任务](TASKS.md) · [路线](ROADMAP.md) · [开发约定](AGENTS.md) · [审查矩阵](docs/architecture/REVIEW.md) · [架构决策](docs/adr/) · [需求](docs/requirements/REQUIREMENTS.md) · [数据库](docs/database/DATABASE_DESIGN.md) · [CI](.github/workflows/ci.yml)
