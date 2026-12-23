# 可信采集与重建任务

## EVID-65 · 旧流程和旧任务清理已完成

V22 只保留版本 60，V23 统一凭证约束名。[清理范围和只读 SQL](docs/database/DATABASE_DESIGN.md) · [ADR 0049](docs/adr/0049-retirement.md) · [验收](docs/testing/TEST_STRATEGY.md)。独立 PostgreSQL 的空库、V18 造数、V21 和 V22 已有新任务升级均通过。清理前 43,964 行，完成后 19,343 行。最终日常、full、19 场景、独立打印、三轮 32 用户、并发执行、6 次强退与 22 项 Chrome 验收均通过。未部署，未对原开发库执行迁移。下一步由维护者检查旧任务数量、备份与批准件，再决定是否合并或迁移。

## EVID-64 · 自描述工作台已完成

ADR 0048。HeroUI v3、React Flow。代理红测与类型检查修复后，前端 64 项、Chrome 6 项通过，石墨图节点颜色调整后重跑两项通过。浅色、石墨、390px、键盘均在独立真实栈验证，截图存 .local。临时移除 demo.ts 后构建并以原文运行查询和重开任务通过。下一步 65 清除旧路径和旧数据，更新部署资料。

## EVID-63 · 版本 60 已实现

V20、V21 和 ADR 0047。check.sh（Java 119、前端原有 60 项）、full verify、两种 32 路付款及商户四处 SIGKILL 通过。19 场景与独立打印任务、五种篡改、重启、扩权重签、15 个共享信封均通过。补强凭证与盐核对后单跑 ProtocolTest、标准采购和打印通过。旧前端单测未检出实际接口不兼容，下一步 64 切换页面及浏览器验收。

## EVID-62 · 批准与续报已完成

V19、独立目录、签名上报和 GET /api/agents 见 ADR 0046。check.sh 通过，另跑 manifest-test.py 两种启动顺序，每轮 13 个身份、8 次拒绝及重启复查通过，已接入日常入口。尚未切换任务，下一步 63 实现版本 60。

## EVID-61 · 契约格式已完成

13 份契约、Schema、字段来源、计划差异和授权上限见 ADR 0045。基线 check 111 项 Java 通过，格式检查及全组 check 114 项通过，追加上限后单跑 ContractTest 和 ObservedTest 通过。19 组来自 V18 的结果投影仅验证静态来源，付款换价等运行时行为留给 63。下一步 62 登记和续报。

## 历史任务档案

下列旧版验证命令与要求不再适用，当前以协议 60 和 ADR 0049 为准。

## UI-62 · 首页、案例和防篡改页，已实现待验收

面向懂技术、但不熟悉 AI 智能体的观众。首页说明一份申请为什么说不清来历，以及编排方、平台、商户各自负责什么。案例页有四个案例，点击授权后在后端现场运行，再依次回答三个问题：发生了什么、证据全不全、结论可不可信。防篡改页是浏览器内的教学演示，不读写真实证据。

首页的三组价格是内置模拟商户的固定值，端到端测试核对三次运行提交的申请完全相同。案例页的经过、调用核对、缺口、对账和血缘都来自接口。实际结果与案例预期不符时改用通用结论，并在页面上说明。没有修改后端接口。根地址改为首页，公开示例的旧链接仍进入工作台。

[实测](docs/testing/TEST_STRATEGY.md#ui-62) · [案例页怎样读证据](docs/learning/05-workbench.md#ui-62--案例页怎样读证据)

## UI-61 · 工作台适配独立执行，已实现待验收

基线 25600d0。工作台改用 /workbench 地址，每个任务有独立网址。顶部先给出中文结论，再列原始代码和首次偏移。补齐采购付款确认、会议预订、等待回执、回执不符、撤销和中断的展示。证据不可信时即使没有 run 也会警示。编排回执在概览中并入所属调用，展开后仍可逐条查看。没有修改后端接口。

[实测](docs/testing/TEST_STRATEGY.md#ui-61) · [结论从哪里来](docs/learning/05-workbench.md#ui-61--结论从哪里来)。三个讲解页面见 UI-62。

## CI-63 · 删除冗余 CI 任务

工作流只定义四项核心检查，发布包构建、HTTPS 验证和上传由汇总任务按事件执行。服务器更新器已切换到 deploy，原生产架构的迁移另行安排。[验证范围](docs/testing/TEST_STRATEGY.md#ci-63)。

## CI-62 · 发布分支改名

PR、推送、发布包上传和主机候选筛选统一使用 `deploy`。旧主机更新器需要[人工同步](docs/deployment/PULL.md)。

## CI-61 · 日常回归精简

PR 与本地 [check.sh](scripts/check.sh) 共用四组检查。PR 从 10 个任务减到 4 个，只构建一次当前后端、启动一个 PostgreSQL 测试实例。保留两领域的真实进程、两组 32 路付款和两次强退后的跨进程核对。历史、负载、过期和容器演练保留在手动与发布验收。

本机日常入口通过，远端新流程未运行。[分组和实测](docs/testing/TEST_STRATEGY.md#ci-61) · [ADR 0044](docs/adr/0044-core-checks.md) · [重启实验](docs/learning/06-ci.md)。

## EVID-60 · 容器与恢复，已实现待验收

基线 ccee3fc。商户、日历、十个角色和独立编排接入内部证据端口。演练只公开 Caddy，运行凭证通过 /run/v1/runs 转交。新增执行方台账和运行标记归档，演练覆盖分服务停机、报价断线、同迁移集回退和隔离恢复。未发布上线。

[ADR 0043](docs/adr/0043-container-evidence.md) · [实测与未覆盖项](docs/testing/TEST_STRATEGY.md#evid-60) · [学习实验](docs/learning/37-container-recovery.md)。

### PR 21 并发与故障回归

在增量重建中复用完全相同的已验签信封，保留独立全量复验。平台停机时核对商户按原字节补报，超时结束的付款以签名回执和台账复核。保留查价 2 秒期限、96 路并发、三轮 32 个用户及唯一付款检查。[CI 诊断与本地复验](docs/testing/TEST_STRATEGY.md#pr-21-并发与补报) · [学习实验](docs/learning/37-container-recovery.md#为什么平台看到付款时编排仍可能显示失败)。

### EVID-58 至 60 审查修复

基线 25600d0。确认、批准、撤销和付款确认在访问数据库前检查签名身份。当前证据和故障测试改用版本 58，归档测试显式选择版本。合并采购测试，保留风险信号、重规划和并发断言。清理旧凭证分支、旧商户报价入口和内部执行快照，保留历史台账、公钥与冻结样本。详见[测试范围与实测](docs/testing/TEST_STRATEGY.md#当前程序与历史基线)和[验签实验](docs/learning/37-container-recovery.md#区分当前程序与历史回放)。

### 交付后精简

以 dfbfd71 为基准，代码与 CI 净减 6,387 行、59 个文件，其中 55 个是和固定提交 dc7bff0 完全相同的历史测试副本。保留冻结样本与历史测试入口。统一版本判断、执行前缺口检查和对账路由，减少一次重复归属查询。历史回归需包含基线提交的 Git 历史。

## EVID-59 · 外部排期与旧流程退役，已实现待验收

新任务统一 external，采购沿用 58，会议使用 59。Rust 编排进程并行采集日程，独立的模拟日历验结论、预订和补报。平台保留两领域历史读取，移除内部派工、租约、恢复和业务台账写入。Java 主源码从 14,220 行降到 10,803 行。运行 `python3 -B scripts/local-stack.py start`，用同一命令的 status 和 stop 检查、停止。未进入 EVID-60。

[ADR 0042](docs/adr/0042-external-scheduling.md) · [实测与范围](docs/testing/TEST_STRATEGY.md#evid-59) · [从预订回溯日程](docs/learning/36-calendar.md)。以下章节记录各步交付时的行为。

## EVID-58 · 模拟商户执行，待验收

从 e59ae39 开始，按[第三步设计](docs/EVIDENCE_STEP3.md)和 [ADR 0041](docs/adr/0041-merchant-execution.md)实施。新 external 采购把下单、付款交给模拟商户。平台按凭证区分运行，在任务锁内独立重建、签发短期结论，接收并复验执行回执。V17、V18 仅追加。版本 57 保持只读，默认 internal，会议不变。

[第 8 节实测和差异](docs/testing/TEST_STRATEGY.md#evid-58) · [学习实验](docs/learning/35-merchant-execution.md)。付款偏移发生在合法下单之后，原订单仍在，拒付没有付款记录。未开始 EVID-59。

- [x] 工作台区分没有执行方的旧任务，纠正版本 58 的不执行提示，补齐付款确认、已执行和可能已执行的展示。旧任务以接口未返回 executions 判断。见 UI-61。

## EVID-57 · 独立采购编排，已验收

审查后修复了不可信图的只读展示、重规划登记和响应丢失重取。四个 external 脚本已加入 CI 的两个并行任务。见 [ADR 0040](docs/adr/0040-external-procurement.md) 和[定向测试记录](docs/testing/TEST_STRATEGY.md#审查后定向修复)。

- [x] UI-61 已完成。醒目显示证据不可信，展示 integrity.unverifiedSegments。即使无法推导 run，也要显示警示，不把历史状态当作可信结论。

基线 4f43203。[修订方案](docs/EVIDENCE_PLATFORM.md) 和 [ADR 0040](docs/adr/0040-external-procurement.md) 界定第二步。默认 internal，设置 agenttrust.flow=external 后，新建采购只在平台确认授权与核验事实，编排、并行查价、有限重试和缺货重规划由独立 Rust 进程完成。工作台把 60 秒签名凭证经开发代理交给编排方，轮询证据图。批准替换授权后独立查价，撤销后不再接收该版消息。

实测 14 个采购场景及第二版共 15 组下单对照无差异。三轮各 32 个会话并发确认均全部通过，每轮 96 次询价。外部组订单和付款都为 0。

新增 V16 保留已有原文，按授权版本约束结束声明。外部流程止于下单申请和独立只读评估。没有写入订单或付款，没有结论接口，未迁移会议或容器。旧流程和冻结样本保留。[场景对照、故障和回归](docs/testing/TEST_STRATEGY.md#evid-57) · [源码实验](docs/learning/34-external-procurement.md)。本次未开始 EVID-58。

## EVID-56 · 独立证据接收，已验收

2026-12-23，从 main 43b74bd 新建 dev/redesign-plantform。论文基线的本地标签 paper-baseline 固定在 e5eba78。按[方案第一步](docs/EVIDENCE_PLATFORM.md)与 [ADR 0039](docs/adr/0039-evidence-intake.md) 实现回环端口、四个签名消息入口、V15 原文与拒收记录、Java 与 Rust 固定向量、schema 3 复验和仅供测试的采购驱动。既有 internal 仍为默认，工作台、旧迁移与冻结样本未改。

本机 [EVID-56 验收表和复现](docs/testing/TEST_STRATEGY.md#evid-56) 覆盖 8 个场景。外部模拟链截至下单申请和运行结束，19 份消息、31 个事件。并发 32/32，金额可追溯到三项操作数。[学习实验](docs/learning/33-evidence-intake.md) 说明如何区分漏用报价、编排改价和收到确认缺失。

本轮复审从 9ad6df8 开始。修复 96 路并行询价和半截请求占位，区分待补充确认与真正越权。查询凭证最多 2 秒，支持一次明确关联的重试。商户失败须验回执，重建重新核对 schema 3 的结构化字段和两方声明。逐项差异见 [ADR 0039](docs/adr/0039-evidence-intake.md#schema-3-结构化检查逐项核对)，复现见[测试记录](docs/testing/TEST_STRATEGY.md#evid-56)。测试库已应用 V15，本轮没有改动或新增迁移。

本步没有新增独立编排进程、用户操作入口、结论接口、商户台账或部署。第一步已由用户验收。以下为旧流程阶段记录。

## DIST-55 · 远程并发、商户日志与角色缓存

2026-12-23，从 main 的 e5eba78 新建 fix/remote-dispatch-retention。本机真实进程首轮复现 22/32 成功。商户在 32 个处理名额前增加有界等待，平台区分 429、408 和无效结果。最终连续三轮 32/32 成功，PostgreSQL 逐任务核实 96 笔独立订单。新增脚本已加入 CI 配置。

商户仅在备份告警后处理末尾未写完的 JSON，写入失败探针返回 503。按回执时间保留至少 24 小时，轮转保留重复次数和签名。角色按派工到期时间再保留 10 分钟，读写时清理。已更正 ROADMAP 第 7 条。未推送、合并或部署。

[ADR 0038](docs/adr/0038-remote-capacity.md) · [复现与回归](docs/testing/TEST_STRATEGY.md#dist-55) · [实验](docs/learning/30-merchant-reconciliation.md)

## DIST-54 · 宿主机 Caddy

[ADR 0037](docs/adr/0037-host-caddy.md) 统一生产入口与签发续期。13 个业务 Pod、15 个内部网络，移除线上 edge Pod。自动更新改为重建 12 个应用 Pod，工作台原子切换并用本机 HTTPS 验证。macOS 本地演练保留隔离入口。上线路径见[手册](docs/deployment/DEMO.md)。

## DIST-47 至 DIST-52 · Podman 6.2.1

|任务|本地实现与验证|
|---|---|
|DIST-47|客户端与引擎版本检查，UID/GID 999 新卷，Rootless 运行时。AWS 仅完成基础环境验证|
|DIST-48|共用 stack.py 和五份模板，隔离测试和部署身份，实测 14 Pod、17 网络|
|DIST-49|Cloudflare 代理、Nginx 源站 TLS、回环 Caddy。实测内部代理，公网需发布后确认|
|DIST-50|加密备份与断网恢复，校验数据库、身份配置和商户日志|
|DIST-51|CI 使用固定摘要 Podman，恢复 deployment push，产物携带控制文件摘要|
|DIST-52|用户单元、定时拉取和备份、失败隔离。真实演练重建 13 个应用 Pod，保留数据库|

首轮已合并并上线，源站证书使用 Let’s Encrypt，保留 Cloudflare 代理。用户级备份和更新的进程退出策略已在主机验证，安装模板同步修正。单域严格验证仍受 Cloudflare 权限限制。

见 [ADR 0036](docs/adr/0036-podman-release.md)、[自动部署](docs/deployment/PULL.md)与[实测记录](docs/testing/TEST_STRATEGY.md)。以下为历次阶段记录。

## CI 并行验收

[工作流](.github/workflows/ci.yml)拆为 5 个并行检查和 1 个汇总及部署演练任务，保留原检查名称和触发范围。[本地验证](docs/testing/TEST_STRATEGY.md#ci-并行验收)通过，远端耗时待实测。

## 部署目录整理

2026-12-23，dev/dist。构建、启停和验收分别使用 build.py、local.py 和 rehearse.py。部署脚本从 26 个减至 22 个。主机控制文件及启动脚本移至 host/，运行包与静态包内共 25 个文件的路径和内容摘要与整理前一致。30 项部署测试、原生 Podman 演练和打包版浏览器检查通过。未推送或发布。

[目录与命令](docs/deployment/DEMO.md#在仓库中找部署文件) · [验收](docs/testing/TEST_STRATEGY.md#部署目录整理)

## DIST-46 · 本地 Podman 原生演练

2026-12-23，dev/dist。本地用五份 Pod 模板、podman kube play 和 17 个网络管理 14 个独立服务。已补跑 HTTPS、角色与商户停机、断网、平台重启、实际候选回退、加密还原和三种宽度的 Chrome 验收。第二次还原核对 574 条事件和 574 份签名。停止后卷与密钥保留。未发布。

[本机运行](docs/deployment/DEMO.md#本机复现) · [决策](docs/adr/0035-podman-rehearsal.md) · [实测](docs/testing/TEST_STRATEGY.md#podman) · [学习](docs/learning/32-single-host-compose.md)

## 分布式改造复核

2026-12-23，对照本地 main 检查 dev/dist。限制首次确认与审批的入口，审批每轮复核首次签名，派工续租与执行收尾校验租约时效。收紧跨语言字段类型和付款输入，复用签名结果缓存逻辑。更新预检按服务身份核对完整性。

Maven 320 项、Rust 7 项、更新器 23 项、Vitest 8 项和 Chrome 29 项通过。原生独立进程、故障恢复与离线打包通过。当时缺少 Docker 运行时，仅完成 Compose 静态核对。容器演练已在上方 Podman 复验中补齐。

[决策](docs/adr/0034-distributed-review.md) · [验收](docs/testing/TEST_STRATEGY.md#分布式改造复核) · [补充确认](docs/learning/29-remote-search.md)

## DIST-46 后端清理

2026-12-23，在 dev/dist 移除独立开发数据库 Compose 和旧同步工具入口。采购和本地日历只使用一次性批次，合成历史限于测试目录。保留原生开发、完整容器编排、本地与远程角色、旧证据核验和崩溃恢复。

Maven 311 项、Rust 6 项、Vitest 8 项和 Chrome 29 项通过。两种模式逐场景对照、角色停机、付款恢复和旧版历史复验通过。

[决策](docs/adr/0033-retire-synchronous-tools.md) · [验收](docs/testing/TEST_STRATEGY.md#后端清理) · [工具调用](docs/learning/26-tool-coverage.md)

## DIST-46 · 单机多容器

2026-12-23 在 dev/dist 完成本机验收。平台、PostgreSQL、Caddy、十个 Rust 角色和商户共 14 个容器。独立私网、按角色挂载密钥、非 root、只读根文件系统和内存上限已实测。两轮采样合计 358.42 MiB 和 336.73 MiB，保留全部独立角色。无跨机高可用。

比价停机、商户停机、网络断开、平台重启、实际候选版本回退与加密恢复通过。Maven 310 项、Rust 6 项、更新器 22 项、Vitest 8 项和 Chrome 29 项通过。未触发远端 CI、推送或线上部署。

[运行](docs/deployment/DEMO.md) · [决策](docs/adr/0032-single-host-compose.md) · [实测](docs/testing/TEST_STRATEGY.md#dist-46) · [学习](docs/learning/32-single-host-compose.md)

## DIST-45 · 迁移其余角色

2026-12-23 在 dev/dist 本地验收。比价、规划、下单提议、付款提议、排期、预订提议、日历各自签名并单独提交，排期事务先行拆分。remote 共十个角色进程和一个独立模拟商户。默认 local，任务、申请、裁决和副作用仍由平台掌握。

14 种采购输入、5 种排期输入的两种时长与本地结果一致。逐个停止十个角色，未产生未经裁决的副作用。Maven 310 项、Rust 6 项、Vitest 8 项、Chrome 29 项及重启、升级、换钥和锚点复验通过。未开始 DIST-46。

[决策](docs/adr/0031-remote-roles.md) · [运行](mock-agents/README.md) · [各次提交与实测](docs/testing/TEST_STRATEGY.md#dist-45) · [学习](docs/learning/31-remote-roles.md)

## DIST-44 · 独立模拟商户与只读对账

2026-12-23 在 dev/dist 本地验收。独立商户核验平台派工，签发回执并同步追加调用日志。规则 4 的远程报价须核对搜索与商户两方签名，才标 TRUSTED_TOOL。持有者可以按任务核对签名清单，区分一致、平台缺失、商户缺失和内容不符。

三搜索进程和商户联测覆盖 14 个采购场景、10 种拒收、跨重启幂等计数、四类对账和离线复验。Maven 308 项、Rust 5 项、Vitest 8 项、Chrome 29 项及重启、规则升级、换钥和锚点回归通过。未迁移其他角色或部署。

[决策](docs/adr/0030-merchant-reconciliation.md) · [本机演示](mock-agents/README.md) · [验收](docs/testing/TEST_STRATEGY.md#dist-44) · [学习](docs/learning/30-merchant-reconciliation.md)

## DIST-43 · 独立搜索智能体

2026-12-23 在 dev/dist 本地验收。采购补充确认复用短事务。V13 增加审批租约阶段，V14 保存派工与结果信封。默认 local，remote 通过回环 HTTP 调用三个独立 Rust 进程，分别验签并核对模拟目录，不自动回退本地。工作区 mock-agents 固定 Rust 1.100.1。

Maven 307 项、Rust 3 项、Vitest 8 项、Chrome 29 项及四个跨 JVM 脚本通过。实际三进程联测覆盖 14 种采购输入、单角色停止、七种拒收、响应丢失、平台重启和离线公钥复验。未接入独立商户、对账或部署。

[决策](docs/adr/0029-remote-search.md) · [运行](mock-agents/README.md) · [验收](docs/testing/TEST_STRATEGY.md#dist-43) · [实验](docs/learning/29-remote-search.md)

## DIST-42 · 采购首次确认短事务

2026-12-22 本地验收。V12 增加派工与租约。采购首次确认在事务外等待，撤销先提交则不下单，丢失结果最多重试一次。排期和补充确认保留原事务。未增加进程、对外接口或密钥。

Maven 303 项、Vitest 8 项、Chrome 29 项、四项跨进程脚本通过。15 个 JVM 退出点。主池 10、32 个并发任务各等待 500 ms 时，独立测量吞吐从 13.86 提升至 43.74 次/秒，确认 P95 从 2306.90 降至 729.93 ms。数据仅代表本机样本。

[决策](docs/adr/0028-short-transactions.md) · [验收与复现](docs/testing/TEST_STRATEGY.md#dist-42) · [实验](docs/learning/28-short-transactions.md)

## Phase 8 · 历史重放、正向溯源与慢速查询

2026-12-22 本地验收。Maven 276 项，另跑全量验签专项 68 项。Vitest 8 项、Chrome 29 项、四进程复验、旧版升级、换钥与锚点回退通过。[复现命令与实测记录](docs/testing/TEST_STRATEGY.md#本轮完整回归)

### 已提交结果重放

付款和首次确认共用 RecordedOutcome。旧程序合成的十组签名历史已固定，仅附测试公钥。 [决策](docs/adr/0024-replay.md) · [练习](docs/learning/27-history.md)

### POLICY-39 · 规则版本与裁决明细

两领域保持原标识。新任务记录规则版本和明细摘要，跨 JVM 升级验证已通过。 [决策](docs/adr/0025-policy.md) · [练习](docs/learning/27-history.md)

### RECON-40 · 外部输入正向溯源

全图核验后按授权和申请前缀复用反查，工作台支持关联列表、键盘跳转与路径高亮。 [决策](docs/adr/0026-forward.md) · [练习](docs/learning/27-history.md)

### 本地慢速搜索与并发撤销

复用真实采购确认事务，仅注入本地商品搜索 Mock。三连接观测到任务锁等待，撤销阻止了后续付款。 [决策](docs/adr/0027-slow-search.md) · [练习](docs/learning/27-history.md)

## Phase 8 · 可信证据采集与决策溯源第一批

2026-12-22 完成并已上线。当天从外部检查，[在线工作台](https://agenttrust.qifanwu.me/)已包含本批界面，首页和匿名 API 返回 200。未登录服务器核对 V11 迁移和部署记录。详见[复现命令与实测](docs/testing/TEST_STRATEGY.md#phase-8)。

|编号|可验证结果|决策|
|---|---|---|
|COLLECT-36|已提交 ROOT 下越权 PAY 随业务回滚仍可验签，缺失的父事件标 UNKNOWN|[0021](docs/adr/0021-rejected-attempts.md)|
|LINEAGE-37|同价接触提示与实际字段违规分离，后者继续由原规则拒绝|[0022](docs/adr/0022-decision-exposure.md)|
|COLLECT-38|采购和排期共用派发边界，工具状态与独立受理记录配对|[0023](docs/adr/0023-query-boundary.md)|

## Phase 7 · 个人作品演示

2026-12-21，OPS-35 · [工作台自动发布](docs/deployment/PULL.md)已完成本地配置。仅 deployment 的 push 通过测试后上传运行包，服务器每 5 分钟检查更新，备份后更新 api 与 edge。18 项模拟测试通过。2026-12-22，`deployment` 提交 0585736 的 CI 通过并上传运行包，线上页面随后更新。服务器上的定时器状态和 `current` 记录尚未核对。见[复验记录](docs/testing/TEST_STRATEGY.md#ops-35)。

2026-12-21，OPS-34 · .me 注册局已委派至 Cloudflare，工作台保持 DNS Only。更换 SSH 单一出口白名单后，使用专用密钥和严格主机公钥校验登录成功。三个容器健康，后端健康状态为 UP，外部 HTTPS 返回 200。独立静态展示页仍未发布。

2026-12-20，DEPLOY-27、SECURITY-28、DATA-29、PERF-30、DEMO-31 完成本地演练。OPS-32 已发布到悉尼单机固定 IPv4，完成公网 HTTPS 和只读复核。OPS-33 已切换至 [agenttrust.qifanwu.me](https://agenttrust.qifanwu.me/)，旧 IP 跳转至 HTTPS 域名。Cloudflare 静态发布、长期告警和自动异地备份未启用。原有开发配置与签名验证保留。

- DEPLOY-27 / OPS-32 · [运行手册](docs/deployment/DEMO.md)覆盖分包、首次启动、IP 证书、加密备份、恢复与回退。CI 仅增加隔离演练，未触发远端构建。
- SECURITY-28 / DATA-29 · 限制写入来源、请求大小和频率，专用角色清理过期任务。V10 追加索引。见 [ADR 0019](docs/adr/0019-public-demo.md)。
- PERF-30 / DEMO-31 · 8 个并发读者、三个静态入口、双主题及移动端，详见[本机实测](docs/testing/TEST_STRATEGY.md#deploy-27)和[学习资料](docs/learning/23-public-demo.md)。公网容量和证书实际续期尚未验证。

## Phase 6 · 增量验签与锚点维护

[本轮总验收](docs/testing/TEST_STRATEGY.md#trust-26)通过 Maven 211 项、Vitest 8 项和 Chrome 20 项。未修改数据库结构、前端或模型接入。

### TRUST-26 · 独立可信锚点自动更新与防回滚

2026-12-18 完成。独立仅公钥进程全量验证已提交快照后发布，默认关闭。已实测双进程竞争、定时推进、显式登记新任务、中断修复、拒绝旧清单和数据库回退。热读者看到新下界后阻止旧付款申请，未新增裁决和付款。独立权限及断电仍待验证。[运行说明](docs/architecture/ANCHOR_PUBLISHER.md) · [ADR 0018](docs/adr/0018-automatic-anchors.md) · [学习实验](docs/learning/22-automatic-anchors.md)

### VERIFY-25 · 增量可信验签

2026-12-18 完成。真实库专项 32 项及四进程复验通过，保留 FULL 对照。320 节点追加 3 项后重建中位数从 122.483 ms 降至 5.010 ms。[实测](docs/testing/TEST_STRATEGY.md#verify-25) · [ADR 0017](docs/adr/0017-incremental-verification.md) · [学习实验](docs/learning/21-incremental-verification.md)

## Phase 5 验收

[上一轮总验收](docs/testing/TEST_STRATEGY.md#ai-24-与本轮总验收)通过后端 195 项、Vitest 8 项、Chrome 20 项、四进程重建、旧版迁移及隔离回滚。开发库未迁移。

## AI-24 · Spring AI 接口与离线隔离

2026-12-18 完成接入设计和本地 Mock 验证。V9 单独保存复核建议，事务外等待，拒绝错误上下文和越权输出。真实模型与智能体执行未启用。[设计](docs/architecture/AI_INTEGRATION.md) · [ADR 0016](docs/adr/0016-advisory-model.md) · [学习实验](docs/learning/20-model-boundary.md)

## TRUST-23 · 历史下界与密钥轮换

2026-12-18 完成本机实验。独立清单识别截尾、同序异值和任务消失，隔离 schema 整体回退及双钥复验通过。清单需人工独立保管。[实测](docs/testing/TEST_STRATEGY.md#trust-23) · [ADR 0015](docs/adr/0015-history-anchors.md) · [学习实验](docs/learning/19-history-anchors.md)

## PERF-22 · 深度、节点、历史与并发

2026-12-18 完成。七组采集与重建、三组锁竞争，10 项通过。[数据及复现](docs/testing/TEST_STRATEGY.md#perf-22) · [ADR 0014](docs/adr/0014-reconstruction-cost.md) · [学习实验](docs/learning/18-history-cost.md)

## RECOVERY-21 · 确认可重入与幂等恢复

2026-12-18 完成。V8 保存签名输入与结果。两领域本地模拟支持同参重发和显式恢复，旧尝试保留，付款独立触发。八处 JVM 退出、八连接确认竞争、三十二连接付款及跨进程重放通过。[ADR 0013](docs/adr/0013-confirmation-recovery.md) · [学习实验](docs/learning/17-confirmation-recovery.md)

## REFACTOR-21 · 按职责拆分与关键步骤注释

2026-12-18 完成。基线 dev a4acafe。项目自有代码中超过 200 行的文件从 26 个降至 0 个。采集、验签、历史授权、业务判断、工作台交互和测试按职责拆分，保留已有协议和事务边界。Maven 160 项、四进程复验、旧版迁移、Vitest 8 项和 Chrome 20 项通过。[验收记录](docs/testing/TEST_STRATEGY.md#refactor-21) · [ADR 0012](docs/adr/0012-module-boundaries.md)

## Phase 5 · 崩溃与恢复

### RECOVERY-20 · 持久化调用开始记录与未完成状态

2026-12-18 完成。基线 dev 6a555b8。V7 追加签名开始记录，受理和重试独立提交。持有者从 `GET /api/tasks/{id}/calls` 按尝试查看终结证据。工具中断与双报价返回后退出都可验出三次未完成受理。Maven 160 项、四进程公钥复验、旧版迁移演练、Vitest 8 项和 Chrome 20 项通过。[实测](docs/testing/TEST_STRATEGY.md#recovery-20) · [ADR 0011](docs/adr/0011-signed-call-starts.md) · [学习案例](docs/learning/16-call-starts.md)

未完成记录不能授权重新执行，恢复入口另见 RECOVERY-21。

### RECOVERY-19 · JVM 崩溃与事务边界实验

2026-12-18 完成。基线 dev 1996cbc。在 PostgreSQL 19 上验证六个退出点、独立公钥重建和同一付款申请重试。确认事务中断仅剩 ROOT。付款提交前未留下付款，提交后可重放原回执。Maven 150 项通过，零跳过。仅新增测试和文档，未实现未完成调用持久化或自动恢复。[复现与失败记录](docs/testing/TEST_STRATEGY.md#recovery-19) · [ADR 0010](docs/adr/0010-crash-experiment.md) · [学习案例](docs/learning/15-crash-recovery.md)

## REFACTOR-18 · 工作台与证据核验拆分

2026-12-18 完成。统一按任务和目标事件核对报告，修正排期场景说明。拆分工作台、样式、排期字段来源与集成测试。PostgreSQL 19 上 Maven 144 项、四进程重建、Vitest 8 项及 Chrome 20 项通过。[复现记录](docs/testing/TEST_STRATEGY.md#refactor-18)

## UI-17 · 蓝白浅色主题与状态色

2026-12-18 完成。浅色工作台采用白色导航和面板、浅蓝画布与蓝色操作。历史任务、核验结果和证据图分开显示通过、待确认与异常，待执行和待核验保持中性。保留 Console 石墨主题。前端构建、Prettier、Vitest 7 项、Chrome 18 项和 Maven 144 项通过。[验证记录](docs/testing/TEST_STRATEGY.md#ui-17)

## UI-16 · Hallmark 石墨主题

2026-12-18 完成。项目级安装 Hallmark 2.0.0，工作台提供浅色与 Console 石墨主题，支持本地记忆和存储不可用时的降级。保留原有交互与证据选中状态。前端构建、Prettier、Vitest 7 项、Chrome 18 项、Maven 144 项通过。[验证记录](docs/testing/TEST_STRATEGY.md#ui-16)

## UI-15 · 工作台与调用图重设计

2026-12-18 完成。安装两项项目级设计技能（仅存本机 `.agents/skills`），新建页增加交互流程示意，历史栏支持搜索，运行后的证据图与检查器联动。保留 UI-14 的核验边界。前端构建、Prettier、Vitest 7 项、Chrome 16 项通过。[演示方法](docs/DEMO_GUIDE.md) · [验证记录](docs/testing/TEST_STRATEGY.md#ui-15)

## Phase 4 — Trusted Evidence Collection & Reconstruction

开发基线 dev 761bfe6。2026-12-18 本机 PostgreSQL 19 通过 Maven 144 项、Vitest 6 项、Chrome 13 项。四进程与旧版迁移演练均通过。[实测、失败记录与复现](docs/testing/TEST_STRATEGY.md#phase-4) · [学习案例](docs/learning/TRUSTED_TRACE_END_TO_END.md)

|编号|已实现并验证|主要入口|
|---|---|---|
|RECON-09|签名合法的分支替换、重复受理、重复输入和声明错配均拒绝|EvidenceGraph、SchedulingEvidence、ProcurementEvidenceChecks|
|LINEAGE-10|采购六字段逐跳核对，计算缺操作数时保留缺口，会议开始追到每个日程原文|ParameterLineage、ProcurementLineage、SchedulingEvidence|
|VERIFY-12|全任务裁决配对、跨领域残留、时间精确核对、追加 V6|ExecutionCheck、DomainRegistry、两个 Ledger|
|COLLECT-11|无共同时间、工具失败可提交和只读复验，中断仍回滚|SchedulingAgents、Slots、TraceService|
|ATTR-13|按相关因果事件排序，保留并行发现、差值和支持证据|Finding、Assessment、execution.findings|
|UI-14|失败入口、来源跳转、参数高亮、执行核验与历史状态分开|Workbench、Inspector、Shell|

## 历史阶段

起点 dev 5fa9218。基线已在项目测试库验证，Maven 80、Vitest 3、Chrome 10、三 JVM 通过。Chrome 有 ResizeObserver 通知，主包有体积提示。

|编号|交付与验收|状态|
|---|---|---|
|FOCUS-01|代码审查、依赖梳理、基线|完成|
|FOCUS-02|撤下评分与诊断 API，迁移恢复与台账安全断言|完成|
|COLLECT-03|调用边界、版本化输入、工具失败、隔离与旧签名|完成|
|RECON-04|统一快照、采购检查分离、字段多跳与前缀隔离|完成|
|UI-05|检查器、可信前缀、金额及污染来源导航|完成|
|QA-06|真库、重启、并发、Chrome、性能、文档|完成|
|DOMAIN-07|ActionDomain 接口、采购实现、通用并行调用（[ADR 0007](docs/adr/0007-action-domain.md)）|完成|
|DOMAIN-08|网关 Executor、V4 领域中立意图与授权、第二个领域 scheduling-v1 及其 HTTP 与工作台（[ADR 0008](docs/adr/0008-domain-neutral-gateway.md)）|完成，[实测](docs/testing/TEST_STRATEGY.md#阶段-3--领域中立网关与第二个领域2026-12-17)|

延续 AUTH-001、PAY-001、CRYPTO-002 的锁、幂等和历史证明。当前本地恢复和独立历史下界的限制见[路线图](ROADMAP.md)。

[阶段 2 验收](docs/testing/TEST_STRATEGY.md)通过后端 92 项、前端 5 项、Chrome 10 项，含旧 JAR 兼容和独立公钥重建。开发库未升级，远端 CI 结果另查。演示见[指南](docs/DEMO_GUIDE.md)，学习从[源码路线](docs/learning/README.md)开始。

按 Git 基线和工作树同口径统计行数，含注释和空行。后端主 Java 27 文件 2577 行 → 25 文件 2373 行。frontend/src（含 CSS 和单测）11 文件 3415 行 → 10 文件 3224 行。后端测试 1388 → 1437 行，浏览器测试 257 → 259 行。Maven、Bun 依赖与锁文件未变。数据库仅新增 Flyway V3。
