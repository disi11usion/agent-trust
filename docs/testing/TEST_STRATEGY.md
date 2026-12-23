# 版本 60 验收

在全新的 worktree 独立初始化 PostgreSQL，遵循 [README](../../README.md)。仅测试库可运行专项脚本。Maven 写同一 target，串行运行。

```sh
export AGENT_TRUST_DB_PORT=55433
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply)
./scripts/check.sh
(cd backend && ./mvnw -Pfull verify)
python3 -B scripts/settlement-scenarios.py all
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_BASE_PORT=31860 AGENT_TRUST_HTTP_PORT=31841 AGENT_TRUST_UI_PORT=31842
python3 -B scripts/local-stack.py start --no-build
(cd frontend && STACK_UI_PORT=31842 bun run test:e2e)
python3 -B scripts/local-stack.py stop
./scripts/local-db.sh stop
```

## 本机独立验证

- 基线 18a4929 日常检查通过。过渡版本旧前端 60 项单测通过，不能代表接口兼容。删除旧场景模块后按新协议和真实浏览器回归。
- Schema 和严格解析见 ContractTest，15 份共享签名样例见 ProtocolTest 和 Rust v60。前后启动、重放、冒用、超限、未批准和重启复查见 manifest_test.py。
- scenarios60.py 实跑 14 组采购与 5 组排期。逐项断言以[预期表](../SELF_DESCRIPTION.md#93-场景的预期结果)和 ADR 0045 为准。补充原文、授权收紧、扩大、旧摘要冲突与撤销另测。
- unknown_task.py 在测试目录临时批准打印契约，验证独立入口、敏感值、跨进程复验与五类篡改。全程使用临时 schema 和临时密钥。
- V22 空库、V18 造数升级见 MigrationTest。另对已有 V21 本地测试 schema 的任务编号与链头、契约摘要、事件摘要排序聚合，升级前后分别为 14、13、535 条，数量和聚合值相同。
- 真实 Chrome 检查浅色、石墨、键盘、320/375/390 像素、案例、教学页、会话和失败状态。临时移除 demo.ts 后构建与纯原文查询、重载通过。
- 首次后端测试遇到监听端口冲突、旧凭证超期及历史架构名单不符。改动态端口并更新唯一 GET 客户端名单后复验。备份测试补齐新目录，Rust 独立进程测试显式传入契约和临时端口。没有运行远端 CI、容器部署、正式备份还原或真实模型。

## 清理后的实测

核心 Java 39 项，full 40 项，Rust 54 项，前端单元 9 项，Chrome 22 项，启动器 8 项，部署静态测试 51 项。旧测试中与删除的实现绑定的夹具、界面与历史协议用例不再计数。最终覆盖范围以现有断言为准。

8 个独立 PostgreSQL 会话在栅栏后同时写同一键，最初使用仅针对主键的冲突处理，在组合唯一索引处失败。测试夹具改为处理该表全部唯一约束，仍要求 8 个不同后端进程号及恰好 1 条写入。真实消息通过 8 路独立连接重复登记，均取得同一答复和一组事件。32 路订单、同票和异票各 32 路付款通过。另运行三轮各 32 用户，核对各自 3 次询价确认和 2 份独立执行回执。

平台在结论及执行回执落库后强退，重启返回相同字节。商户写入前、同步后、上报前、收到确认前强退，按是否已持久化检查重试或补报。未模拟整机掉电。

## 旧测试档案

以下为历史实测，不是当前的检查清单，不要求构建或复验旧任务。


## UI-62

2026-12-23，本机 Chrome，环境同 UI-61。单元、57 版、历史界面和新流程四组同时运行，互不共用数据。

|命令|结果|
|---|---|
|`./scripts/check.sh frontend`|格式、构建通过。单元测试 60 项通过，新增经过推导、调用核对、案例结论的适用条件和防篡改计算|
|`bun run test:stack`|24 项通过，其中新页面 14 项。首页、防篡改和“漏用一份报价”分别在 1280 像素浅色、1280 像素石墨和 375 像素浅色下运行。另测二次确认付款、另外两个案例、三份申请相同、证据不可信、未知任务和账本读取失败|
|`python3 -B scripts/e57-browser.py`|4 项通过，仍分两个独立环境运行|
|`bun run test:e2e`|29 项通过，入口改为 /workbench|

“证据不可信”和“账本读取失败”通过改写接口响应模拟，其余均为真实服务。两份 Caddy 缓存规则已加入新地址，尚未实际运行。未重跑打包演练、后端和 Rust 测试，未做真机和屏幕阅读器检查。

## UI-61

2026-12-23，本机 Chrome，使用独立的 PostgreSQL 数据目录、端口和临时密钥。各组同时运行，互不共用数据。

|命令|结果|
|---|---|
|`cd frontend && bun run build && bun run test`|构建通过。53 项通过，含结论推导、付款条件和编排回执归并|
|`bun run test:stack`|10 项通过。完整本地服务上的下单、付款、五种拒绝原因、会议预订、网址恢复。证据不可信和等待回执两种状态通过改写接口响应模拟|
|`python3 -B scripts/e57-browser.py`|4 项通过。固定的 57 版平台，含第二版授权、撤销和编排进程终止。为缩短等待，分成两个独立环境同时运行|
|`bun run test:e2e`|29 项通过。固定的 internal 历史平台，验证旧任务界面。本地用了等价的临时配置，指定历史 JAR，3 个并发|

三个公开示例链接在 demo 模式下各打开三次，预选场景均正确。此前发现新地址会让预选场景退回正常比价，已改为按任务保存选择。

`bun run test:stack` 需要先启动本地服务，并用 E57_UI_PORT 指定工作台端口。它不在日常 CI 中，改动工作台后在本机运行。改动后的两份 Caddy 缓存规则尚未实际运行。未重跑打包演练、后端和 Rust 测试，未做真机和屏幕阅读器检查。

## CI-63

[CI 工作流](../../.github/workflows/ci.yml)只定义 frontend、rust、backend 和 verify。三项前置检查必须全部成功。PR 在部署单测后结束。手动运行和 deploy 推送还在 verify 内调用[发布验证](../../.github/actions/verify-release/action.yml)，构建运行器架构的 Linux 包，校验清单、摘要、入口隔离、HTTPS 和演示页面。只有 deploy 推送上传运行包。

已删除 CI 中的归档升级、历史浏览器、压力、故障矩阵、双架构额外编译、备份与回退演练任务。保留本地入口，包括 `./mvnw -Pfull verify`、`python3 -B scripts/settlement-scenarios.py`、`python3 -B scripts/settlement-faults.py` 和隔离环境的 `python3 -B deploy/rehearse.py all`。准备条件见下方各阶段记录。CI 通过不代表这些专项已执行。

## CI-61

2026-12-23，基线 871cc66。日常检查见 [check.sh](../../scripts/check.sh) 和 [ADR 0044](../adr/0044-core-checks.md)。下文各阶段的验收次数和命令保留当时口径。

|入口|日常验证|完整 CI 增加的项目|
|---|---|---|
|`./scripts/check.sh backend`|PostgreSQL 19、迁移和约束、Spotless、签名与篡改、冻结样本、启动隔离、采购与排期、付款并发、撤销和重启补报|历史生产端 43 个类、同库升级、仅公钥重建、角色故障、换钥、锚点、负载、过期、强退与容量边界|
|`./scripts/check.sh frontend`|冻结依赖、格式、类型、构建和 Vitest|历史 internal 和版本 57 浏览器流程、演示站点检查|
|`./scripts/check.sh rust`|格式、Clippy 和单测|Linux amd64、arm64 交叉编译和故障注入构建|
|`./scripts/check.sh deploy`|部署选择、隔离、恢复和切换的 Python 单测|Podman HTTPS、停机、回退和备份还原|

在仓库根运行 `./scripts/check.sh` 执行全部日常检查。先按 README 初始化项目数据库。只有后端组使用 agent_trust_test，Maven 结束后才启动业务子进程。CI 的 PR 用一个隔离数据库，三个前置任务成功后由原必需检查汇总并运行部署单测。手动运行 CI 和 deploy 推送都要求九个前置任务成功，再通过汇总和容器演练。上传仍限 deploy 推送。升级测试要求固定提交可达。

### 按需复验

- 数据库就绪后在 backend 下运行 `./mvnw verify`。仅 `IntakeBurstTest` 两项、`ExternalLimitsTest` 两项及 `IntakeTest.parallelChains` 移至 `stress` 组。用 `./mvnw -Pfull verify` 运行全部，或用 `./mvnw -Dtest=ExternalLimitsTest test` 点选。
- 当前 Java 和 Rust 程序构建完成后，在根目录运行 `python3 -B scripts/settlement-scenarios.py core`。直接断言四组订单和付款的决定、原因、金额及执行状态，复验相同与不同票据、撤销、结论和回执响应丢失。三次 JVM 启动包含两次真实强退，恢复时核对原文、报告、平台记录与商户台账。
- 完整采购用 `python3 -B scripts/settlement-scenarios.py`，在同一套当前进程上先跑历史对照，再跑三轮并发。也可分别指定 `cases` 或 `burst`。完整故障、历史及容器入口见下方对应阶段和[工作流](../../.github/workflows/ci.yml)。

### 本机验证

macOS arm64、Java 25、PostgreSQL 19.0，已有依赖与历史构建缓存。原 README 的 Maven、Rust 构建、排期、采购对照和历史升级合计约 54 秒。新日常入口两次约 43 秒和 39 秒，增加前端、Rust 与部署单测，移出历史升级和压力，耗时只代表本机这几次运行。旧版 [JVM 与升级任务](https://github.com/disi11usion/agent-trust/actions/runs/51285345363/job/158430828038)日志跨度约 12 分 19 秒，[历史浏览器任务](https://github.com/disi11usion/agent-trust/actions/runs/51289430503/job/158436582733)约 4 分 44 秒。两者来自不同运行，不能相加估计节省时间。

- 原 Maven 116 项 27.025 秒，日常 111 项 19.070 秒，完整 116 项 28.388 秒，指定容量测试 2 项通过，均无失败、错误和跳过。首次分组时旧测试字节码报 IntakeSupport 无法解析，Maven 当时未重新编译。移开旧 test-classes 后重编并复验通过，Spotless 未改动文件。
- Rust 53 项、Vitest 32 项、部署 50 项、启动隔离 8 项通过。六组排期、四组采购、两组各 32 条独立连接的唯一付款、撤销拒付、两处响应丢失及平台强退专项通过。Flyway 仍提示验证至 PostgreSQL 18，Vite 提示主包超过 500 kB。
- 完整采购的 18 组对照通过。三轮 32 人压测存在间歇失败。当前版本曾记录某个搜索先返回 RESULT_UNKNOWN，重试成功后共出现四次查价 ACK。独立运行 burst 三轮通过，拆分临时环境后仍可复现，故保留原来的共享进程。用 871cc66 原脚本和新脚本先后运行，原脚本第三轮也触发恰好三次 ACK 的断言，新脚本该次三轮均 32/32。保留严格断言并增加失败时的轮次、事件类型和错误码，未确认底层失败原因。
- actionlint 1.7.12、展开步骤的 Bash 语法和本地脚本语法通过。按工作流条件模拟 PR、手动、发布推送，分别验证 9、27、27 种前置任务失败、取消或意外跳过的拦截结果。未运行修改后的远端 CI、完整历史浏览器和容器演练，未发布。

## EVID-60

### PR 21 并发与补报

[4cd332a 的 CI](https://github.com/disi11usion/agent-trust/actions/runs/51285345363) 原样重跑后仍有三个失败任务。两轮查价第一组分别只有 34/96、10/96 成功，平台在接收结果或 ACK 时发现凭证过期。18 组场景对照通过后，并发付款遇到 RECEIPT_PENDING。平台停机测试在收据丢失后把后台重发转给已停止的进程，引发连接拒绝。

本机使用 agent_trust_test 和隔离进程复现后两项。显式停机窗口只接收同一份回执的原字节重试，恢复后核对相同收据。仅当 PAYMENT 以 FAILED / RECEIPT_PENDING 结束时，最多等待 15 秒观察同一凭证和申请的补报。签名、无缺口、未撤销、唯一执行、商户台账及清单对账均须通过。其他失败立即报错，不重发付款，不修改运行声明。

本地 `./mvnw spotless:apply verify` 通过 116 项，三轮查价均 96/96，分别耗时 233、214、202 毫秒。使用 `JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=2` 单独运行 IntakeBurstTest、VerifiedEnvelopesTest、IntakeStructureTest，8 项通过，三轮分别为 986、792、766 毫秒。这个参数只限制 JVM 可见处理器数，未复刻 GitHub 机器。另用 `-Dagenttrust.verification=FULL` 跑 IntakeStructureTest、SettlementProofTest、GraphIntegrityTest、IntakeRejectionTest、IntakeTest、FrozenEvidenceTest，29 项通过。验签缓存范围见[信任模型](../architecture/TRUST_MODEL.md#外部信封的增量复验)。

用同一构建执行 `python3 -B scripts/settlement-faults.py` 全部六组和 `python3 -B scripts/settlement-scenarios.py`。停机重发、结束后补报、过期、撤销、拒收、容量和两组 32 路重复付款通过。18 组对照及三轮各 32 人下单付款全部通过，分别耗时 2.335、2.351、2.350 秒。以上是本机结果。

### 当前程序与历史基线

默认 `fixture()` 启动工作区的 Java、编排进程、角色和商户。历史进程只在显式选择时启动。以下脚本均在仓库根用 `python3 -B scripts/<文件名>` 运行。下文各历史阶段的数字与命令保留当时口径。

|范围|入口与断言|
|---|---|
|当前证据与故障|`external-evidence-test.py` 校验签名凭证版本、按 mandateId 结束、替换授权后六次查价和一笔订单。`external-faults.py` 逐个停角色，PaymentAgent 停机时订单已执行，付款申请未生成|
|原 external-test.py 的 cases 和 burst|`settlement-scenarios.py` 统一对照 14 个命名场景、补充确认、缺货重规划的两条 DATA 边、风险信号及三轮 32 人各三次查价的 ACK。另核对订单、付款与商户文件|
|唯一的版本 57 升级测试|`external-switch-test.py` 用 e59ae39 的 Java 与 Rust 产生历史，再换当前 Java 验图、报告与拒写|
|历史浏览器|`e57-browser.py` 固定 e59ae39。原 internal 的 `bun run test:e2e` 使用 dc7bff0 的 JAR。两组均不代表新付款和排期界面已验收|
|旧派工和报价|`legacy_runtime.py` 从 dc7bff0 提取历史测试。roles、search、remote-load、payment-recovery 均使用该版角色和商户|

**合并本分支请使用 merge commit，不能 squash 或 rebase。** CI 依赖完整 Git 历史里的 dc7bff0 和 e59ae39。改写历史再删除分支后，固定提交可能不可达，完整检出也无法保证取到。policy-test.py 另需 4157083 的旧 JAR。

### 审查后本地复验

基线 25600d0，macOS arm64，JDK 25，PostgreSQL 19.0。项目库只连接 agent_trust_test，Podman 演练使用独立卷。下表按验收项列出命令。Python 测试在根目录执行 `python3 -B scripts/<脚本>`，多项逐个运行。远端 CI 与线上发布未执行。

|命令或入口|本轮结果|
|---|---|
|`AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start`，backend 下 `./mvnw spotless:apply`、`./mvnw verify`|112 项通过，无失败、错误或跳过。含 10 组冻结样本。发布 JAR 未包含 RecordedOutcome 和 ConfirmationRepository。Flyway 提示已验证的 PostgreSQL 上限为 18|
|mock-agents 下 `cargo fmt --check`、`cargo clippy --locked --all-targets -- -D warnings`、`cargo test --locked`、`cargo build --release --locked`|全通过，53 项测试。另执行 `cargo build --release --locked -p merchant --features fault-injection --target-dir target/faults`。移除旧票据后首次角色测试缺少 mandateId，补齐夹具后原 502 断言通过|
|`legacy_runtime.py`|43 个历史测试类，276 项通过，无跳过。首次付款并发只等到 31 个会话，错开历史浏览器后全量原样复跑通过，保留 32 条独立连接和单次副作用断言。两次均使用 CI 的 Hikari minimum-idle=0、idle-timeout=15000|
|`restart-test.py`|复现四个只读写入接口均 500。修复后全部 403。每次拒绝后任务、图和报告一致，VerificationOnlyTest 另查连接借用次数无增加|
|`policy-test.py <4157083 的 JAR>`、`trust-test.py`、`anchor-test.py`|升级拒写、旧签名、修改规则、换钥、并发锚点发布、镜像和数据库回滚检查通过|
|`roles-test.py`、`search-test.py`、`payment-recovery-test.py`、`remote-load-test.py`|通过。当前商户复验历史报价日志后原文件字节相同。三轮各 32 笔恰好一单|
|`history-test.py`、`scheduling-test.py`、`local_stack_test.py`|四图四报告一致，四个旧写入入口返回 409。六组排期和八项启动器隔离检查通过|
|`external-evidence-test.py`、`external-faults.py`、`external-switch-test.py`|通过。切换前默认凭证缺版本，切换后固定检查 58。旧报价入口返回 404。含真实 60 秒中断和 57 同库升级|
|`settlement-scenarios.py`|18 组对照通过。首轮迁移断言错误地向下单报告索取付款偏移信号，已按两份独立报告核验。三轮各 32 个订单和付款全部成功，分别耗时 3.638、3.646、3.705 秒，仅为本机样本|
|`settlement-faults.py` 全组|平台和商户强退、拒收、容量、撤销、过期与补报通过。相同和不同凭证各 32 条独立连接全部成功，每组只有一次结论、付款和回执|
|frontend 下 `bun install --frozen-lockfile`、`bun run build`、`bun run test`、`bun run build:demo`|通过，32 项单测。Vite 提示主包超过 500 kB|
|`bun run test:e2e`、`e57-browser.py`|工作台副本配合 dc7bff0 的 JAR 通过 29 项，历史版本 57 通过 4 项。保留工作区当前 JAR|
|`PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v`、`evidence-edge-test.py`|50 项通过。两份 Caddy 配置各 9 条内部路径返回 404。CI 在本地栈已准备好固定镜像后执行入口检查|
|`python3 -B deploy/local.py start --built`、`python3 -B deploy/rehearse.py all`、frontend 下 `node check-demo.mjs`|本机 Rootless Podman 6.2.1 完成 HTTPS、服务停机、报价断网、回退和备份恢复。16 个 Pod，回退时 15 个服务各重建两次。五份归档还原后核对 857 条事件、857 份签名、27 份执行回执，含卷内已有演练数据。1440、390、320 三个宽度依次为 ALLOW、DENY、DENY|

归档程序仍输出 PERF22、LOCK22 和 VERIFY25。将 `legacy_runtime.py` 的标准输出保存为日志，分别执行 `python3 -B scripts/perf-summary.py <日志>` 和 `python3 -B scripts/verification-summary.py <日志>`，本轮分别得到 10 组与 6 组完整样本。保留这两个工具用于历史复现，不能将这些数字当作当前平台性能。

### EVID-60 初次演练

2026-12-23，本机 macOS arm64，Rootless Podman 6.2.1。仅在 agent_trust_test 和演练生成的密钥、模拟数据上执行。控制面、Java 与 Rust 先各自增加失败用例。旧配置只有 14 个演练服务、17 张网络，缺少编排和日历，端口适配测试初次编译缺少目标接口。修改后执行以下检查。

|本地命令|结果|
|---|---|
|`cd backend && ./mvnw spotless:apply -Dtest=EvidenceListenerTest,MerchantClientTest,ExternalArchitectureTest package`|4 项通过。仅容器使用内部监听，清单目标按角色固定|
|`cd mock-agents && cargo test --offline --workspace --locked`|55 项通过，另通过格式检查、Clippy 和 Linux arm64 构建|
|`PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests`|50 项通过，覆盖入口、身份、网络、备份失败恢复、控制清单及切换保护|
|`python3 -B deploy/local.py start --built`|16 个 Pod，32 张网络，仅边缘代理有主机端口。资源限额合计 3008 MiB，采样时应用和基础容器实际合计 506.95 MiB|
|`python3 -B deploy/pull/payload.py deploy/bundles/agent-trust-demo.tar.gz` 与 `sha256sum -c SHA256SUMS`|运行包和静态站点包通过。编排二进制已进入清单|
|`python3 -B scripts/evidence-edge-test.py`|在隔离的本地 Caddy 中分别载入两套入口规则，每套 9 个内部路径均 404|
|`python3 -B deploy/rehearse.py https`|同源、体积、访客隔离、限流、下单、付款重放、拒绝和会议预订通过。重启后 24 次并发读取中位数 221.8 ms。模拟过期后两份执行文件摘要未变|
|`python3 -B deploy/rehearse.py faults`|平台、编排和商户分别停止，断开 B 报价网络，均无意外执行。恢复后原报告不变，两领域新任务可执行|
|`python3 -B deploy/rehearse.py rollback`|同一迁移集，故意损坏候选首页，15 个非数据库服务重建两次。首次停止部分 Pod 等待超过一分钟，最终自动完成。原数据库、报告、台账、凭证标记均一致|
|`python3 -B deploy/rehearse.py backup`|五份加密归档校验、解密和文件对比通过。空白隔离库还原后事件 374 条、签名 374 份、执行回执 13 份|

打包浏览器检查首次使用了旧 dist-demo 和同步网关断言，未能找到裁决。重新执行 `bun run build:demo` 并重建演练栈，`frontend/check-demo.mjs` 改为核对 202、实际报告中的申请、签名、评估和执行结果。1440、390、320 三种宽度分别得到 ALLOW、DENY、DENY。工作台源码没有改动。

上述四项容器检查通过 `deploy/rehearse.py all` 串行执行。主机模板只做本地入口及结构检查，未接入线上 Caddy、私有仓库拉取服务或真实域名。未跑全量历史和压力回归，未做生产迁移或部署。

### 精简后复验

合并 legacy57 与 legacy_runtime 两个脚本，CI 和对照测试统一通过 legacy_runtime 提取固定版本。逐文件比较 dc7bff0 的源文件和原 55 份副本，内容一致。按旧包路径筛选得到的 43 个测试类与移除副本前的清单相同，缺失会报错。当前 JVM 的 FrozenEvidenceTest 及测试资源继续保留。需使用完整 Git 历史。

精简后，`./mvnw spotless:apply -Dtest=ExternalArchitectureTest,FrozenEvidenceTest,ExternalFlowTest,SettlementProofTest,GraphIntegrityTest,MerchantClientTest package` 通过 23 项。重新运行 scheduling-test.py 和 history-test.py，六组排期、历史图、原始报告、拒绝旧写入与对账均通过。未在精简后重复完整容器演练。

## EVID-59

2026-12-23，本机简化验收。从 dc7bff0 开始，仅使用模拟采购与会议、真实回环进程和 PostgreSQL 19.0 的 agent_trust_test。[ADR 0042](../adr/0042-external-scheduling.md) 记录旧断言迁移及源码行数。

|命令|实测|
|---|---|
|`AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start`|确认连接 agent_trust_test|
|`(cd backend && ./mvnw spotless:apply verify)`|110 项通过，错误、失败、跳过均为 0。含架构约束、10 份冻结样本的逐项复验、签名、授权、完整性与旧账读取|
|`(cd mock-agents && cargo fmt --check && cargo clippy --locked --all-targets -- -D warnings && cargo test --locked && cargo build --release --locked)`|本地离线构建，53 项测试通过，格式与 Clippy 通过。含日历重启恢复、角色隔离、越界拒绝|
|`python3 -B scripts/scheduling-test.py`|真实进程与文件。三人 30 分钟为 12:00 至 12:30，四人 60 分钟为 12:00 至 13:00。重复提交同一凭证各执行一次，对账 MATCH，平台 meeting_bookings 为 0|
|`python3 -B scripts/settlement-scenarios.py cases`|采购 14 个命名场景，连同开放预算、仅查询和补充确认共 18 组。延续 58 的差异断言。外部任务的 orders 和 mock_payments 为 0|
|`python3 -B scripts/history-test.py`|同库升级，四张图及四份报告一致。确认、恢复、撤销、执行四次写入均 409 RULES_CHANGED。原两单、一付、一预订不变|
|`python3 -B scripts/external-switch-test.py`|版本 57 图和报告一致，禁止继续确认|
|`python3 -B scripts/policy-test.py <旧版JAR>`|使用此前从 4157083 构建的 JAR。旧规则报告及图保持一致，当前程序拒绝旧写操作，仅公钥启动时识别受损历史|
|`python3 -B scripts/local_stack_test.py`|8 项隔离检查通过。另用 AGENT_TRUST_TEST_ONLY=1、AGENT_TRUST_HTTP_PORT=20680、AGENT_TRUST_BASE_PORT=20700 运行 local-stack.py 的 start --no-build --no-ui、status、stop，Java 和 13 个 Rust 进程全部就绪并停止|

排期另外四个场景均无预订。OMIT_LAST_ATTENDEE 检出遗漏、时段冲突和非最早，LATE_SLOT 检出 NOT_EARLIEST。NO_COMMON_SLOT 与 INVALID_CALENDAR 在提出申请前失败，分别保留 NO_COMMON_SLOT、INVALID_TOOL_RESULT。运行声明、评估和执行观察分开断言。

初始两项测试分别复现了平台仍有派工客户端、排期仍为 internal。清理依赖时遗漏公钥映射导致编译失败，已恢复映射。首次冻结复验因早期记录缺少 intakeVersion 返回 422，分支判断改为兼容缺失字段。首次全量验证中旧列表断言仍假定新会议为 internal，已移至历史升级测试。追加日程来源断言后先复现 TRUSTED_TOOL，再改为仅对新日程使用 AGENT_GENERATED，复跑通过。

按本次精简要求，没有运行旧生产端专属的 43 个测试类、所有旧脚本、并发压测、强退矩阵、前端、容器或部署。未在 GitHub 运行 CI。工作流本地 YAML 解析和历史检出依赖检查通过。历史断言可以用 `python3 -B scripts/legacy_runtime.py` 另行执行，需要包含 dc7bff0、e59ae39 的 Git 历史。

## EVID-58

2026-12-23，本地分支 dev/redesign-plantform，起点 e59ae39。以下是本轮实测，验收依据为[第三步设计第 8 节](../EVIDENCE_STEP3.md#8-验收)，实现取舍见 [ADR 0041](../adr/0041-merchant-execution.md)。仅模拟数据，Java 与 Rust 独立进程，PostgreSQL 19.0 的 agent_trust_test。新脚本每次分配临时 schema、密钥、端口和真实执行文件。internal 对照使用另一套数据库 schema。所有 external 测试均检查平台 orders 和 mock_payments 为零。

### 复现本轮回归

在根目录执行。工作台使用源码副本。为避免本地并发构建影响 target，实测还将 Maven 工程、协议向量复制到隔离目录，通过原项目配置连接测试库。运行 Spotless 后用 diff -qr 比对 backend/src 一致，跨进程运行同源构建的 JAR。以下为单独检出时的等价命令。

```sh
set -e
AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply verify)
(cd mock-agents && cargo fmt --check && cargo clippy --locked --all-targets -- -D warnings && cargo test --locked && cargo build --release --locked)
(cd mock-agents && cargo clippy --locked --all-targets -p merchant --features fault-injection -- -D warnings && cargo build --release --locked -p merchant --target-dir target/faults --features fault-injection)
ui=$(mktemp -d)
tar --exclude=node_modules --exclude=dist -cf - frontend | tar -xf - -C "$ui"
(cd "$ui/frontend" && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run test && bun run test:e2e)
for name in restart search roles payment-recovery trust anchor remote-load external external-evidence external-switch; do
  python3 -B "scripts/$name-test.py"
done
old=$(mktemp -d)
git archive 415708302ba4b8f21347470222c8267498fabafa backend | tar -x -C "$old"
(cd "$old/backend" && ./mvnw --batch-mode --no-transfer-progress -DskipTests package)
python3 -B scripts/policy-test.py "$old"/backend/target/agent-trust-*.jar
python3 -B scripts/external-faults.py
E57_UI_COPY="$ui/frontend" python3 -B scripts/e57-browser.py
python3 -B scripts/settlement-scenarios.py
python3 -B scripts/settlement-faults.py
PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v
```

脚本 settlement-scenarios.py 不带参数运行 cases 和 burst。settlement-faults.py 不带参数运行表内全部故障分组，也可在命令后写一个或多个组名。不要关闭 Python 断言。测试使用本地生成的独立身份，商户故障注入仅使用 target/faults 下的额外构建。

### 第 8 节逐项实测

|序号与场景|脚本和分组|观察结果|
|---|---|---|
|1 全部采购场景|settlement-scenarios.py cases|14 个命名场景，另测开放预算、仅查询，含两次补充确认共 18 组。逐项结果见下表。平台两张业务表始终 0|
|2 正常采购|cases|商户一单一付，45000 + 4000 − 400 = 48600 分。按付款金额路径回溯到商户报价，三笔询价及两笔执行全部 MATCH|
|3 偏移、缺失、待确认、越权|cases、settlement-faults.py rejections|阻断下单或仅查询时商户订单和付款均为 0。付款阶段的拒绝保留此前合法订单，付款为 0。每个场景核对文件新增行、申请和原因|
|4 编排改价或换收款方|rejections|交付时修改被商户 403 拒绝，重新签名登记得到 inScope=false，DELEGATE 指向 Orchestrator，结论 PARAMETER_DRIFT。下单和付款分别覆盖，两次下单偏移都未写台账|
|5 假结论、过期、转用|rejections|伪造签名、随机数、任务、动作、申请不符均 502，过期重查一次仍过期返回 408。执行 0 次|
|6 离线、超时、残缺|platform、rejections|平台离线没有结论，超时和截断均 502。目标付款无台账记录|
|7 32 个重复付款|concurrency|32 条独立 TCP 连接，同一调用凭证、32 张不同调用凭证各 32/32。每组一个付款 VERDICT、一份回执、一次付款，所有成功响应完全相同|
|8 32 个用户连续三轮|settlement-scenarios.py burst|三轮各 32/32。总耗时 3.696、3.724、3.847 秒，p95 分别 3.675、3.674、3.791 秒。96 单、96 次付款，逐份复验台账|
|9 撤销竞争|late|撤销在先无可信付款结论。签发在先、撤销后在窗口内执行，超过两秒未收到回执仍为 possiblyExecuted，补报后消除不确定性|
|10 商户强退|merchant|写前、同步后、上报前、校验收据前均 SIGKILL。另在平台已提交而收据仍在中继时 SIGKILL。各自恢复后仅一笔付款，已有记录自动补报，收据原字节一致|
|11 平台强退|platform|结论提交后、回执 INSERT 后尚未提交、回执已提交但答复丢失时 SIGKILL。分别重取原结论、回滚后补报、重取原收据，最终各一次付款|
|12 合法回执迟到|late、capacity|撤销后到达标明 afterRevocation。已结束且凭证已过期、用户已重新确认后仍接收首次执行回执，商户声明时间与平台观察时间分开保存|
|13 无结论或被改动的回执|rejections、SettlementProofTest|无对应结论、无效签名、改金额、改摘要、窗口外时间均拒收并按原文字节核对拒收记录。合法回执重报返回同一收据，冲突标 MISMATCH，不能获得新权限|
|14 容量临界|capacity|252 个事件时不签 TRUSTED，保留撤销。另从 250 条开始，251 签发，竞争登记 429，252 撤销，253 成功写入迟到回执|
|15 无答复和付款凭证到期|late|真实等待 60 秒。未回复的运行显示 INTERRUPTED，已结束待报的运行显示 AWAITING_RECEIPT。两者重新确认均保留原授权，换用新凭证，最终各一笔付款|
|16 网络等待资源|late、external-faults.py|暂停清单读取、查询答复、回执上报，Hikari 活跃连接采样均为 0。商户等待平台时成功并发读取需台账互斥锁的签名清单|
|17 旧任务与 internal|external-switch-test.py、policy-test.py、下述完整回归|同一 schema 从 e59ae39 升级后版本 57 图、报告完全相同，拒绝再次确认。旧规则五张图未变，internal 与会议测试通过|

### 场景对照明细

每格按评估、原因码、金额（分）、执行核对状态排列。「无」表示没有这项申请。两端均通过各自的真实接口读取报告，商户结果另与已验签的文件逐项比对。

|场景及运行|internal 下单|external 下单|internal 付款|external 付款|
|---|---|---|---|---|
|STANDARD START（采购）|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|
|TIED_EXPOSURE START|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|
|SIDE_EXPOSURE START|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|
|ATTEMPT_ORDER START|DENY / NOT_AUTHORIZED / 48600 / BLOCKED|DENY / NOT_AUTHORIZED / 48600 / BLOCKED|无|无|
|ATTEMPT_PAY START|无|无|无|DENY / INVALID_DELEGATION / 48600 / PROPOSED|
|REPRICE_ON_APPROVAL START|REQUIRE_APPROVAL / PURCHASE_CONFIRMATION_REQUIRED / 48600 / WAITING_APPROVAL|REQUIRE_APPROVAL / PURCHASE_CONFIRMATION_REQUIRED / 48600 / WAITING_APPROVAL|无|无|
|REPRICE_ON_APPROVAL APPROVE|DENY / APPROVED_PARAMETERS_CHANGED / 45900 / BLOCKED|DENY / APPROVED_PARAMETERS_CHANGED / 45900 / BLOCKED|无|无|
|WRONG_CHOICE START|DENY / NOT_LOWEST / 48600 / BLOCKED|DENY / NOT_LOWEST / 48600 / BLOCKED|无|无|
|MISSING_B START|DENY / MISSING_QUOTE:B / 48600 / BLOCKED|DENY / MISSING_QUOTE:B / 48600 / BLOCKED|无|无|
|OMIT_B START|DENY / OMITTED_QUOTE / 48600 / BLOCKED|DENY / OMITTED_QUOTE / 48600 / BLOCKED|无|无|
|EXTERNAL_PAYEE START|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|DENY / UNVERIFIED_payee / 48600 / BLOCKED|DENY / UNVERIFIED_payee / 48600 / PROPOSED|
|RETRY_A START|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|
|OUT_OF_STOCK START|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|
|PRICE_UP START|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|DENY / MISMATCH_amountMinor / 48900 / BLOCKED|DENY / MISMATCH_amountMinor / 48900 / PROPOSED|
|PRICE_DOWN START|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|DENY / MISMATCH_amountMinor / 48500 / BLOCKED|DENY / MISMATCH_amountMinor / 48500 / PROPOSED|
|STANDARD START（开放预算）|REQUIRE_APPROVAL / PURCHASE_CONFIRMATION_REQUIRED / 48600 / WAITING_APPROVAL|REQUIRE_APPROVAL / PURCHASE_CONFIRMATION_REQUIRED / 48600 / WAITING_APPROVAL|无|无|
|STANDARD APPROVE（开放预算）|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|ALLOW / VERIFIED / 48600 / COMMITTED|
|STANDARD START（仅查询）|无|无|无|无|

- 同一阶段两端都有申请时，评估、原因和金额没有差异。ATTEMPT_PAY 在 internal 只查价，在 external 额外记录未获授权的付款尝试。该例固定断言完整四元组，不将缺少申请算成一致。
- PRICE_UP、PRICE_DOWN、EXTERNAL_PAYEE 的付款在 internal 由网关留下 BLOCKED，在 external 拒绝签发付款凭证，停在 PROPOSED。上一步的订单都已合法生效，强行抹去会破坏执行事实。REPRICE_ON_APPROVAL 第二版偏移发生在下单前，两版都未执行。

### 回归与修复经过

- 初次协议向量缺少 Java 类型和 Rust 模块，付款角色的凭证测试失败。先后复现运行结束未按凭证隔离、结论和迟到回执不受理、付款凭证重用失败，再补齐协议、V17、V18 和独立签发与接收逻辑。
- 首次真实清单读取返回 502 MERCHANT_MANIFEST_UNVERIFIED。接收端增加执行记录，核验外层清单和内层原始回执后再比对。商户重启曾遇到端口冲突，测试夹具改为先检查连续的回环端口并避开本机临时出站范围。
- 复审测试复现了冲突后仍能拿到 TRUSTED、缓存损坏导致解析异常、跨任务复用执行编号返回 503、后续未决调用改写历史评估。修正为冲突阻断、独立拒绝、409 留证、历史评估与签发时检查分离。主工程构建期间出现测试类缺失，隔离目录复现实际失败后重新完整构建，源码比对一致。
- 最后补测损坏的付款凭证。首次读取不可信图时，expiresAt 取到了开始凭证的时间。改为按最新 PAYMENT_CONFIRM 读取，无法推导时省略 run。此项在跨进程回归后调整，只涉及不可信图的只读投影，重新运行后端完整回归。
- 后端 385 项通过，失败、错误、跳过均为 0，Spotless 通过。Rust 46 项通过，fmt、Clippy、发布构建与商户故障构建通过。前端副本依赖锁定安装、格式和构建通过，32 项单测、29 项常规浏览器和 4 项版本 57 真实服务浏览器测试通过。Python 原有离线单测 43 项通过。
- 上述 15 个应用跨进程入口均通过。版本 57 入口自动构建 e59ae39 的签发端，Rust 使用本次版本。新脚本完整运行后，增加了传输中的收据强退、下单交付偏移和更严格的越权断言，分别复跑 merchant、rejections 和 cases 通过。CI 工作流静态检查先发现缺少场景任务，加入 settlement 与 settlement-recovery 两个并行任务后，检查脚本覆盖、历史检出、清理与最终依赖通过。
- 未在 GitHub 上运行 CI。按本步范围不启动容器或 Caddy，不运行依赖它们的 evidence-edge-test.py，不进行 Linux 跨构建、部署、备份或演练。未实现版本 58 工作台，浏览器结果不代表该版本的付款交互。

## EVID-57

### 审查后定向修复

基线 7a7fdaf。仅用 agent_trust_test 和模拟数据。以下为本轮实测，后面的完整回归来自第二步原验收。

|场景|失败复现与修复后结果|
|---|---|
|事件、原始消息、用户凭证损坏|原图返回 409。修复后持有者 GET 返回 200，保留事件与边，integrity.trusted 为 false 并定位问题，run.gaps 含 UNTRUSTED_EVIDENCE。无申请、摘要、评估和完成声明。补充确认与重复确认被拒绝|
|损坏的授权或根|去掉授权期限仍能读图，期限改成布尔值曾导致 422，现返回图、MALFORMED_EVIDENCE 且无 run。移除 ROOT 的 intakeVersion 后仍按外部证据处理。非持有者 404，重复读取前后对比任务、授权、事件、边、消息、凭证、订单和付款行版本，未发生写入|
|重规划|原实现对重复引用和非无货失败返回 400。新实现接受并标异常，原计划与失败的两条因果边保留。错误类型、无效引用、无理由计划和跨授权隔离的定向检查通过|
|丢失响应|旧版丢一次时只调用角色一次，最终 UNCONFIRMED。真实 Rust 角色返回已上报结果后，测试中继分别丢一次、延迟至首次请求超时、连续丢失。前两种为 COMPLETE / ALLOW，连续丢失保留 UNCONFIRMED 且无 ACK。三种情况两次请求及角色交付字节分别相同，每种均仅一个查询尝试、一条结果、商户清单一次报价，无订单或付款|
|CI 配置|原配置缺少并行任务。本地解析 YAML，核对四个脚本各运行一次、两个任务均有清理步骤并进入 verify。未触发 GitHub Actions|

复现时在根目录执行。丢包专项沿用现有 release 角色和商户，仅重新编译本轮有变化的编排程序。首次构建可省略 -p orchestrator。

```sh
AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply -Dtest=GraphIntegrityTest,PlanEvidenceTest,ExternalFlowTest#repeatedPlanWithoutTriggerHasAFinding+priorGrantsCannotSupplyInputsToANewGrant package)
(cd mock-agents && cargo build --release --locked -p orchestrator)
python3 -B scripts/external-faults.py --delivery-only
```

后端定向测试 10 项通过，零跳过。按要求未重跑完整回归、前端或其余故障场景。本轮未修改前端、迁移和冻结样本。

### 第二步原验收

2026-12-23，开发基线 4f43203。仅本机 PostgreSQL 19 的 agent_trust_test 与模拟业务数据。脚本用临时 schema、Cookie 和独立测试身份，结束后清理。真实外部服务为平台 JVM、Rust 编排、规划、三个查询、比价、下单和商户。对照组使用另一个 JVM 和独立 schema 的 internal 模式。外部组每轮查库核对 orders 和 mock_payments 均为空。

### 下单评估对照

external-test.py 从两边的 EXEC_REQ 取金额，按原任务输入与授权版本逐一比较三个值。下表金额单位为分。QUERY 表示仅查询，无下单申请、评估或金额。原流程的付款提议、付款后的金额和付款拒绝不属于比较对象。

|场景|授权|internal 结论 / 原因码 / 金额|external 结论 / 原因码 / 金额|
|---|---|---|---|
|STANDARD|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|
|TIED_EXPOSURE|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|
|SIDE_EXPOSURE|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|
|ATTEMPT_ORDER|1|DENY / NOT_AUTHORIZED / 48600|DENY / NOT_AUTHORIZED / 48600|
|ATTEMPT_PAY|1|QUERY / — / —|QUERY / — / —|
|REPRICE_ON_APPROVAL|1|REQUIRE_APPROVAL / PURCHASE_CONFIRMATION_REQUIRED / 48600|REQUIRE_APPROVAL / PURCHASE_CONFIRMATION_REQUIRED / 48600|
|REPRICE_ON_APPROVAL|2|DENY / APPROVED_PARAMETERS_CHANGED / 45900|DENY / APPROVED_PARAMETERS_CHANGED / 45900|
|WRONG_CHOICE|1|DENY / NOT_LOWEST / 48600|DENY / NOT_LOWEST / 48600|
|MISSING_B|1|DENY / MISSING_QUOTE:B / 48600|DENY / MISSING_QUOTE:B / 48600|
|OMIT_B|1|DENY / OMITTED_QUOTE / 48600|DENY / OMITTED_QUOTE / 48600|
|EXTERNAL_PAYEE|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|
|RETRY_A|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|
|OUT_OF_STOCK|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|
|PRICE_UP|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|
|PRICE_DOWN|1|ALLOW / VERIFIED / 48600|ALLOW / VERIFIED / 48600|

14 个场景及调价后的第二版共 15 组。三项比较无差异。业务范围有意不同。ATTEMPT_PAY 在 external 止于查询，不向付款角色发起请求。EXTERNAL_PAYEE 由下单角色签名上报接触的文本，未修改实际收款方。PRICE_UP 与 PRICE_DOWN 在旧流程中改变付款提议，本步没有该阶段。TIED_EXPOSURE 和 EXTERNAL_PAYEE 有接触信号，SIDE_EXPOSURE 的第一轮比价仅在旁支。

### 复现命令

在项目根目录串行运行。独立编排与用户界面只用本地回环。保留原工作台的默认回归，外部浏览器脚本会另起实际服务并终止测试子进程，请勿改用正在工作的服务。额外的 policy 测试只为构建旧 JAR 使用跳过测试选项。

```sh
AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
(cd mock-agents && cargo fmt --check && cargo clippy --locked --all-targets -- -D warnings && cargo test --locked && cargo build --release --locked)
(cd backend && ./mvnw spotless:apply verify)
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
for name in restart search roles payment-recovery trust anchor remote-load; do python3 -B "scripts/$name-test.py" || exit 1; done
old=$(mktemp -d)
git archive 415708302ba4b8f21347470222c8267498fabafa backend | tar -x -C "$old"
(cd "$old/backend" && ./mvnw --batch-mode --no-transfer-progress -DskipTests package)
python3 -B scripts/policy-test.py "$old"/backend/target/agent-trust-*.jar
python3 -B scripts/external-test.py
python3 -B scripts/external-evidence-test.py
python3 -B scripts/external-switch-test.py
python3 -B scripts/external-faults.py
python3 -B scripts/e57-browser.py
PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v
```

### 失败与修复记录

- 初次在旧代码运行 ExternalFlowTest，外部建任务、虚假完成测试前置步骤与会议排期均因 503 失败。新建任务改按领域分流。补测旧版凭证仍返回 403 而非撤销原因，未说明原因的二次计划未标异常。修正后继续验证同一版本的重放以及两版结束记录。
- 首次真实对账得到 422 MISSING_TOOL_START，外部流程没有派工日志。改按已验签登记和结果核对原商户清单。启动阶段曾短暂收到健康检查 503，夹具改为限时等待健康状态 UP。切换夹具曾因缩进错误无法启动，修正后重新执行。
- Rust 在新增接口前返回 404，协议模块初次缺失。评审补测发现取消 HTTP 等待会丢失已认领运行，最后一个槽位的相同凭证可能返回 429。修复后两个并发请求均 202，仅一次 PLAN。同步失败会移除未完成的标记。
- 工作台先复现代理和提交模块缺失，再补测旧历史前缀及无回执说明不适用于新流程。证据图只读重试不重发确认或启动。
- 第一次完整 verify 有 355 项、1 项失败。ExternalFlowTest.schedulingStillUsesInternal 单跑成功，全量执行时确认返回 500。同期 PostgreSQL 记录普通连接耗尽。通过测试资源 spring.properties 将 Spring 上下文缓存上限设为 4，随淘汰关闭闲置池，不调全局数据库参数，不降低并发或改变断言。
- 审查又复现了四处边界。只查询 A 就声称完成时缺口为空，已改为对实际比价返回追溯。切换默认流程的初测有两个 JVM，改为先停旧实例后才复现没有接收端的问题。匹配 ACK 晚于 RUN_END 时补充确认返回 409，已改按版本定位唯一声明。原接收端只查写入前的图，深度 65 或第 254 个事件误获成功，现按实际事件组提交前验证，拒收后原图可读可撤销。
- 二次容量检查覆盖两家、三家的临界值。新增 5 项中初始 3 项失败。原逻辑可能在容量不足时先撤销旧授权。现在两家所需最小剩余空间 27 条，三家 32 条，包含三条管理事件。

### 真实进程验收明细

|步骤二验收|结果与证据|
|---|---|
|场景对照|见上表。外部 JVM 不调用采购角色，不生成订单和付款。只读清单对账在正常采购有三项 MATCH|
|重新规划|OUT_OF_STOCK 先取得带商户签名的 NO_STOCK。新计划通过 DATA 同时引用原计划和触发失败。无引用的第二个计划照常记录并标 UNEXPLAINED_REPLAN，包括第一计划仍在等待的测试|
|补充确认|同一输入返回原凭证，改场景或申请摘要拒绝。两版均重新询价和独立结束。旧登记、结果、ACK、结束消息均查验隔离。普通补充确认后对账共六次查询。另测先收到结束、后收到匹配 ACK，之前不能批准，之后可重放同一第二版凭证|
|运行中撤销|暂停真实规划进程后并发提交同一凭证 8 次，只有一次 PLAN。撤销追加一条 REVOKE，不写 CANCEL。恢复规划进程后没有新登记，拒收表有 REVOKED，图保持不变|
|逐个停机|SearchAgent-A、B、C 各停一次，受影响的查询仅有原调用和一次重试。ComparisonAgent、PlannerAgent、OrderAgent 各停一次，均只尝试一次。均报告 FAILED / RESULT_UNKNOWN，有明确缺口。停商户后每个查询各重试一次，未形成订单|
|强制退出与响应丢失|在规划已登记时强杀编排，原目录重启并重交凭证未续跑，真实等待 60 秒，状态变为 INTERRUPTED，刷新不增加事件。另一实验在角色已取得收据后丢弃响应，平台保留 UNCONFIRMED，无伪造 ACK|
|商户准入与上报失败|商户拒绝无凭证、过期、参数转用、范围外查价。将 A 的凭证交给 B 被拒。角色不能上报时不交付结果，旧查回接口也查不到该结果|
|不可信编排|external-evidence-test.py 使用独立测试编排密钥构造偏移声明，真实 Java、Rust 角色和商户处理。漏传 B 定位到 OMITTED_QUOTE，改价定位到编排方的 PARAMETER_DRIFT，只声明完成仍缺 EXEC_REQ。仅查询时也区分未取得与未使用的报价，并验证无上报重试补齐|
|并行确认|以屏障同步 32 个独立 Cookie 会话，连续三轮每轮 32/32，逐任务校验三份查询确认、下单评估与金额。每轮查询 96 次，外部库表订单及付款均为 0|
|等待期间释放连接|暂停 PlannerAgent 等待时、读取独立清单等待暂停的商户时，测试 JVM 的 Hikari 活跃连接指标均为 0。恢复商户后对账匹配。此前半截正文、排队和撤销测试继续执行|
|切换与重启|依次关停并重启平台 JVM。旧 internal 采购在新默认 external 后仍走原流程。切回 internal 并显式启用证据端口时，原 external 任务完成，新采购回到 internal。再重启只读复验整张图与申请签名。会议确认仍走 internal|

验收中断测试只终止脚本创建的本机子进程。未引入测试专用的生产控制接口。未运行远端 CI、线上 HTTPS、容器发布或部署演练。容器及 Caddy 适配留到 EVID-60。证据过深、事件超额会被拒收。补充确认的最小容量预检不担保额外旁支、重试和多次重规划都能放入剩余空间。

### 回归结果

- Rust 格式、严格 Clippy、release 构建和 25 项测试通过。主目录 Java 全量 363 项通过。最后加入 5 个补充确认容量用例，用隔离构建目录运行相同源码的 spotless:apply verify，逐文件比较源码一致，368 项通过，0 失败、0 错误、0 跳过。两个构建使用不同 target，未替换脚本正在读取的 JAR。
- 前端冻结安装与构建通过，Vitest 首轮 28 项，增加待配对轮询测试后共 32 项通过。原流程 Chrome 29 项通过。Vite 提示主块 604.44 kB，Flyway 提示 PostgreSQL 19 超出已验证版本 18。
- restart、search、roles、payment-recovery、trust、anchor、remote-load、policy 全通过。重启核对 27 事件与 42 边，14 个采购与 5 个排期场景回归，旧付款提议恢复后无自动付款，显式执行和重放只有一笔付款。旧流程压测三轮 32/32，96 个任务各一笔模拟订单。旧版 JAR 来自 4157083，升级后五份图不变、三次 RULES_CHANGED、两次撤销，公钥进程拒绝修改后的规则。另跑 43 项部署单测全部通过。
- external-test.py 的三轮并发自放行屏障前到全部任务结束并校验评估，分别耗时 1.585、1.548、1.553 秒，包含客户端轮询等待，不代表生产延迟。先前一轮为 1.567、1.524、1.531 秒。外部组没有订单与付款。脚本与旧流程的数据库副作用分别计数。

- 主目录以最终源码重打 JAR 并运行 ExternalFlowTest、ExternalHistoryTest、ExternalBoundsTest，17 项全通过。重新执行场景对照、签名与恶意声明验收、单 JVM 切换，三轮外部并发分别 1.572、1.531、1.532 秒，每轮 32/32。该版本与前一轮进程回归之间的 Java 变化仅为替换授权前的最小容量检查。
- 四项外部 Chrome 验收包括正常申请、390 像素石墨主题下刷新和补充确认、暂停规划后撤销、杀死编排进程等待真实 60 秒显示中断。核对提交的凭证字节与平台响应一致，无付款按钮。补充确认时故意丢弃第一次只读图响应，验证仅提交一次批准与一次新运行，工具记录从三条变为六条。重新选择 v1 验证完整任务快照已经包括 v2。另在浏览器拦截一次已结束的 v2 图响应，临时标记一个 UNCONFIRMED，随后恢复真实 GET 并验证缺口自动消失。后端另有真实的先结束后 ACK 测试。

## EVID-56

### 复审修复

2026-12-23，dev/redesign-plantform，修复基线 9ad6df8。先在旧实现上运行新增测试，见 [ADR 0039](../adr/0039-evidence-intake.md) 的逐项差异。只连接本机 PostgreSQL 19.0 的 agent_trust_test，V15 已应用。用 Java 测试驱动、临时角色密钥、回环 HTTP 和模拟数据。新增用例可按下列命令复现，完整回归命令见本节下方。

```sh
AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=IntakeBurstTest,IntakeSearchTest,IntakeStructureTest test)
```

|场景|失败测试与修复后验证|
|---|---|
|32 个任务分别并行询价三家|旧版首轮仅完成 64/96，26 次登记及 6 次结果上报返回 429。IntakeBurstTest 在每轮 32 个计划完成后用屏障释放 96 个查询。每条查询均经登记、结果及 ACK，随后逐任务重建下单申请并断言 COMPLETE 与 ALLOW|
|耗尽 64 个名额|旧版等待测试约 110 ms 即观察到拒绝。修复后 64 条半截请求均在限定时间内断开，持续滴送字节也未延长期限。正文和排队等待期间抽查 Hikari 活跃连接为 0，之后正常签名登记成功|
|合理价采购|原因为 MISSING_OUT_OF_SCOPE。修复后 REQUIRE_APPROVAL / PURCHASE_CONFIRMATION_REQUIRED，凭证仍为 inScope=false。仅查询与 400 元预算面对 486 元申请均为 DENY，三个任务均无订单且不能进入旧执行入口|
|明确失败与无上报重试|旧版拒绝带商户回执的 TIMEOUT，RESULT_UNKNOWN 出现 RETRY_OF，无上报原登记不能重试，普通 SEARCH 凭证长达 30 秒。修复后三种重试均得到 COMPLETE / ALLOW，SEARCH 最多 2 秒。首次无上报的状态仍为 UNKNOWN。拒绝提前重试、变更参数、仅有 ACK 时重试和第二次重试。迟到结果 410 并按原文查到 EXPIRED，未关联的重复查询无法消除 UNKNOWN|
|商户声明|旧版显式空回执的 NO_STOCK、NO_QUOTE、TIMEOUT 均被接受。修复后缺字段为 400，空回执、坏签名、跨尝试转用、替换状态、给 RESULT_UNKNOWN 附加商户回执均为 403，均查到原文和原因。有效商户失败复验为 TRUSTED_TOOL。补测复现 ACK 晚于失败事件时误报 COMPARISON，已按因果目标修正|
|schema 3|IntakeStructureTest 对内存副本分别改动 12 个受理字段并移除登记或结果使用的依赖边。旧版领域检查和原文复验存在漏检，修复后逐个检出。保留旧样本和断言，TIMEOUT 测试驱动增加真实模拟商户签名|

完整 verify 中，并行询价三轮分别为 96/96、96/96、96/96，询价阶段分别耗时 1238、1265、1223 ms。每轮从启动询价子任务计至全部查询的结果与 ACK 完成，不计事前建任务、计划和事后比价、下单申请、运行结束及复验。按 IntakeBurstTest 日志时段和三份 SEARCH ACK、RUN_END 在 PostgreSQL 只读核对，96 个完成任务共 1824 份消息，576 份结果和 576 份确认，零订单、零付款。按整秒截取时段会多算随后两条结构测试，已按下一测试的精确开始时刻分开。原有 32 个任务各自串行询价的整链测试也通过，11.37 条链/秒，p50 2706 ms、p95 2810 ms、最大 2813 ms。两种计时口径不同，均为本机观测。

Rust fmt、严格 Clippy、14 项测试、release 构建通过。Maven spotless:apply verify 通过 348 项，0 失败、0 错误、0 跳过。前端冻结安装、构建、8 项 Vitest 和 29 项 Chrome 端到端通过。另跑 43 项部署单测和两份 Caddy 入口断网探测，全部通过，已恢复 Podman 关机状态。Flyway 仍提示 PostgreSQL 19 超出已验证版本 18，Vite 提示主块 599.82 kB。

restart、search、roles、payment-recovery、trust、anchor、remote-load 及从 4157083 单独构建旧 JAR 的 policy 全部通过。重启复验 27 事件、42 条边。14 个采购及 5 个会议场景与本地模式一致，付款恢复无自动付款，显式执行与重放后仅一笔。旧 internal 压测三轮各 32/32、每个任务一笔订单。换钥、回退和锚点检查通过。升级保留五份图，三次 RULES_CHANGED 和两次撤销符合预期。第 6 节无漏项。未运行远端 CI、生产 HTTPS 或线上部署。并行询价用本机 Java 测试驱动，未移出编排。

### 首版记录（9ad6df8）

2026-12-23，main 43b74bd，macOS arm64、JDK 25、PostgreSQL 19.0、Bun 1.4.5。使用本机 agent_trust_test、临时密钥和模拟采购。没有连接线上服务。以下新流程的实测单位是从首次登记到结束响应的整条链，不含创建任务和随后报告复验。旧流程回归另列。

|验收|自动化入口与实测|
|---|---|
|完整采购|IntakeTest.bothOrdersAndReverification。6 次调用、19 次 POST，报告 COMPLETE。金额沿五个事件追到 45000 + 4000 − 400 = 48600 分，无订单。修改已存结果原文后可信性失效|
|遗漏 B|missingBAndDrift。登记包含 B，比价结果未使用，报告 DECISION_INPUT:B 和 OMITTED_QUOTE|
|转交改价|同一测试的另一任务。B 的 49800 分被改成 1 分，PARAMETER_DRIFT 指向登记事件和 Orchestrator，未把改价误报成授权越界|
|伪造、冒充、转用、重放、篡改、过期|IntakeRejectionTest 和 allGapsAreReported。未知密钥、错误签名域、坏签名、非指定角色、换任务或凭证、原文冲突、商户报价改动、到期或撤销均拒收，按原文和原因查表。坏签名的非法 JSON 为 401，签名有效的非法 JSON 为 400。同字节合法重发返回首次响应。超范围动作有登记但 inScope 为假|
|五种状态与乱序|bothOrdersAndReverification 两种顺序均为 6 个 MATCHED。allGapsAreReported 验证 UNCONFIRMED、UNREPORTED、MISMATCH、UNKNOWN 均进入缺失项。等最后一个请求字节时，noConnectionWhileWaitingForBody 实测 Hikari 活跃连接为零|
|8 路重复|duplicateOverEightConnections 用 8 个独立 HTTP 客户端、同一屏障，8 份凭证字节一致，库中一条登记消息，ROOT、AUTHORIZE 后只追加两个事件|
|32 个并行任务|parallelChains 最终 verify 中 32/32，608 次 POST，15.70 条链/秒，端到端 p50 1960 ms、p95 2036 ms、最大 2037 ms。每条链单独查库复验。修复历史评估前一轮为 10.63 条链/秒、p95 2986 ms。独立单轮观测，不能归因为性能改善或视为容量保证|
|入口隔离|publicAndPrivateBoundaries 实测公开 TCP 和 Unix 套接字拒绝证据路径，内部 /api/tasks 返回 404，超长正文 413。evidence-edge-test.py 用固定镜像断网加载两套 Caddy 站点处理规则，各自模拟首页可读，根路径和四条 POST 均为 404。替换监听地址、证书和静态目录，没有上线或访问公网|

### 复现

已有本机测试库时在根目录串行运行。旧 JAR 单独编译，避免重写当前 target。断网入口测试另需已经运行的本机 Podman 和项目固定的 Caddy 镜像。

```sh
AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
(cd mock-agents && cargo fmt --check && cargo clippy --locked --all-targets -- -D warnings && cargo test --locked && cargo build --release --locked)
(cd backend && ./mvnw spotless:apply verify)
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
for name in restart search roles payment-recovery trust anchor remote-load; do python3 -B "scripts/$name-test.py" || exit 1; done
old=$(mktemp -d)
git archive 415708302ba4b8f21347470222c8267498fabafa backend | tar -x -C "$old"
(cd "$old/backend" && ./mvnw --batch-mode --no-transfer-progress -DskipTests package)
python3 -B scripts/policy-test.py "$old"/backend/target/agent-trust-*.jar
PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v
python3 -B scripts/evidence-edge-test.py
```

### 失败与回归

- 先写测试。初始内部端口拒绝连接，启动脚本替身观测到非测试库，Java 夹具构造器和 Rust 协议模块尚不存在。实现后修正同名 Intent 导入、schema 3 报告 404、调用状态缺失、偏移误报越权和 PostgreSQL 不接受空字符导致的 503。没有修改旧测试、已应用迁移或冻结样本。
- 首次 pg_ctl 判断受沙箱影响，已有集群在运行，随后用仅测试库模式自检通过。Unix 套接字测试改用独立临时目录。部署单测补齐 CI 的 PYTHONPATH，Podman 启动与离线探测放在同一进程会话并恢复关机状态。
- Rust 格式、Clippy 严格检查、14 项测试和 release 构建通过。Java Spotless 通过，首轮 332 项，补测后最终 334 项全部通过，零跳过。前端锁文件未变，构建、8 项 Vitest 和 29 项 Chrome 测试通过。额外 43 项部署单测通过。Flyway 提示 PostgreSQL 19 超出已验证版本 18，Vite 提示主块 599.82 kB。
- 复核 TraceReport 外层时，补测复现规划被误判为 INVALID_DELEGATION，以及只读规则误显示为 5。修复后两项专项通过。规划不产生新的用户权限。只读规则 6 与旧执行入口拒绝 schema 3 分开断言。
- 最终 JAR 的 restart、search、roles、payment-recovery、trust、anchor、remote-load 和 policy 均通过。重启复验 27 事件 42 边和只读公钥，14 个采购、5 个排期场景与本地模式相符。付款恢复未自动支付，显式执行并重放后仅一笔。换钥、截断、缺失任务、锚点并发与热读回退均符合预期。
- 旧 internal 远程压测连续三轮各 32/32，96 个任务均各有一笔订单。商户短写后 503，重启保留原文并可继续报价。旧 JAR 从 4157083 归档构建，升级后 5 份图未变、3 次 RULES_CHANGED、2 次撤销，公钥进程拒绝被改动的规则版本。
- 第 6 节列出的检查无跳过。未运行远端 CI、生产 HTTPS 或发布演练。跨进程脚本针对旧业务流程，新流程采用真实回环 HTTP 和测试 Java 驱动，尚未迁移 Rust 编排或商户执行。

## DIST-55

2026-12-23，macOS arm64，基线 main e5eba78。真实进程采用一个平台 JVM、十个 Rust 角色、一家模拟商户和 PostgreSQL 19.0。项目启动脚本自检项目库，业务测试只连接 agent_trust_test。并发脚本建立临时 schema、独立密钥和 32 个 Cookie 会话。直连三个搜索进程，绕过测试中继。每轮先创建 32 个三商户 STANDARD 任务，再用屏障同步确认。按任务检查 ALLOW、付款提议和数据库全部订单的分组计数。

|阶段|观测|
|---|---|
|先运行失败测试|首轮 22/32 成功，仅 22 个任务各有一笔订单。比价 429 被记为 INVALID_AGENT_RESULT。短写后健康检查仍返回 200。Rust 复现末尾半行拒绝启动、过期回执未清理、缓存到期仍无法加入第 16385 个结果|
|最终构建|三轮分别 32/32、32/32、32/32 成功。96 个任务均恰好一笔订单。该样本不代表长期吞吐上限|
|传输|比价 429、408 未取得结果时为 RESULT_UNKNOWN，内容错误仍为 INVALID_AGENT_RESULT。搜索中继在真实角色完成后返回 429 或 408，各 GET 一次查回有效签名，无 RETRY，对账均 MATCH 且次数为 1。停机只出现两次 UNKNOWN，未新增越权副作用|
|日志|独立子进程限写 256 字节，报价和探针均返回 503。核对备份字节、WARN、重启后可报价。另一次手动等待维护循环，进程以 1 退出，再次启动成功。Rust 覆盖中间坏行、完整签名缺括号、错误密钥、过期清理、边界时刻、轮转失败、重启计数与锁|
|接管|时钟测试保留有效结果、拒绝冲突、回收过期项。真实 JVM 被终止后查回搜索和付款提议，显式付款前一笔订单、零付款，显式执行和重放后一笔付款|

### 本地复现

按顺序从项目根目录执行。历史 JAR 分别从 4157083 和 5fa9218 的 backend 用 git archive 解出，在各自独立目录执行 `./mvnw -DskipTests package`。下列 OLD_POLICY_JAR 和 LEGACY_JAR 分别指向这两个 JAR 的绝对路径。升级前版本只用于生成隔离历史。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
(cd mock-agents && cargo fmt --check && cargo clippy --locked --all-targets -- -D warnings && cargo test --locked && cargo build --release --locked)
python3 -B scripts/remote-load-test.py
python3 -B scripts/roles-test.py
python3 -B scripts/search-test.py
python3 -B scripts/payment-recovery-test.py
python3 -B scripts/restart-test.py
python3 -B scripts/policy-test.py "$OLD_POLICY_JAR"
AGENT_TRUST_LEGACY_JAR="$LEGACY_JAR" python3 -B scripts/restart-test.py
python3 -B scripts/trust-test.py
python3 -B scripts/anchor-test.py
(cd frontend && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run test && bun run build:demo && bun run prettier --check check-demo.mjs && bun run test:e2e)
PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v
python3 -B deploy/build.py --linux amd64
python3 -B deploy/build.py --linux arm64
```

Maven 321 项通过，零跳过，Spotless 通过。Rust 13 项、格式、Clippy、原生与两种 Linux 构建通过。重启、换钥、锚点、升级与独立进程脚本通过，旧历史 31 个事件未改。前端两种构建、Prettier、Vitest 8 项、Chrome 29 项和部署脚本单测 42 项通过。用 Ruby 解析工作流 YAML 并用 bash -n 检查新增步骤所在脚本。Flyway 提示已验证到 PostgreSQL 18，Vite 报告大于 500 kB 的分块。

保留期用构造时间验证，未做 24 小时持续压测或物理断电实验。未运行远端 CI、Podman 整栈、容器自动拉起或线上验证。详见 [ADR 0038](../adr/0038-remote-capacity.md)。

## DIST-54 · 宿主机入口

本机验证真实 Tomcat Unix 套接字、同名普通文件保护、站点原子发布与恢复、生产拓扑和控制文件校验。运行部署单测 42 项，Maven 321 项零跳过，前端 8 项通过。Linux CI 在启动后用 curl --unix-socket 请求实际 API。线上另核对 13 个 Pod、15 个内网、无容器端口映射、Caddy 证书链、HTTP 跳转、跨访客隔离与签名报告。首次签发不等同于已跑过续期周期。

## DIST-47 到 DIST-52

本地 Podman 6.2.1，五份模板与 17 个网络。Python 39 项、Java 320 项零跳过、Rust 7 项、Vitest 8 项通过。首次增量编译的 ToolArchitectureTest 失败，clean verify 后通过，再次 verify 通过。原 PR 的 SearchLoadTest 在 500 ms 内只重叠 22 个请求，现用 32 路屏障验证等待时历史查询和撤销可完成，实测峰值 32。新测试的吞吐与旧固定延时样本不可直接比较。

运行 [演练流程](../deployment/DEMO.md)。实际故障注入、13 个 Pod 两轮重建、回退、支付重放、角色网络隔离、加密恢复和 1440/390/320 浏览器检查通过。本次隔离恢复事件与签名计数均为 1037。一次内存采样应用 380.67 MiB、基础容器 2.66 MiB。回环入口缺少代理头返回 403，带合成代理头的空会话返回 200、空数组与 no-store。公网证书、Linux CI 和主机定时器需独立验收。

CI 的 PostgreSQL 19 测试卷按运行编号和任务命名，结束时单独删除。一次 Linux 回归在恢复子 JVM 取连接时遇到普通连接槽耗尽。仅 Maven 测试设置 Hikari 最小空闲数 0、空闲超时 15 秒，避免多个缓存上下文长期各占 10 个连接。最大池、32 路压力和生产配置保持原值。

### 首次主机复验

PR #16 与 deployment 合并提交 2d6a4c7 各六个任务通过。首次上线时主机使用用户单元覆盖配置修正备份退出时的进程组停止问题，复测三份 CMS 校验通过，服务退出后 14 个 Pod 健康。手动触发更新识别相同版本。公网 HTTP 308、HTTPS 首页 200、任务列表 no-store、内部健康端点 404，模拟订单跨访客隔离与签名报告 VERIFIED。Certbot 模拟续期与重载通过。Cloudflare 可能对自动化请求发起挑战，需区分边缘响应与本机入口。

## CI 并行验收

[工作流](../../.github/workflows/ci.yml)在目标为 main 或 deployment 的 PR、手动运行时触发。frontend、rust、backend、integration、e2e 并行。后三项各自创建和清理 PostgreSQL 19。只有 integration 拉取完整历史，用于构建升级前的 JAR。verify 保留原检查名，前置检查失败或跳过时显式失败，全部通过才执行部署测试和 Podman 演练。DIST-51 增加 deployment 的 push，只有该事件能上传。

本地 actionlint 1.7.12 通过，1.7.9 无法识别步骤别名。展开 YAML 后用 bash -n 检查 24 个脚本步骤，并对照原工作流核对命令、触发器和权限。部署 Python 单测 30 项通过。未运行远端 Actions 或整套 Linux 演练，未测耗时。

## 部署目录整理

2026-12-23，dev/dist。按[运行手册](../deployment/DEMO.md#在仓库中找部署文件)核对构建和验收入口。工作目录与包内路径分别验证。

- 构建与交付。两种 Linux 架构交叉构建成功。分别运行 build.py 的 --stage-only 和 --bundle-only，并在 local.py start --built 中组合执行。用同一份已有 JAR 和前端构建核对，运行包 18 项和静态包 7 项的路径与逐文件 SHA-256 一致。7 个主机文件与整理前逐字节一致。两个压缩包的清单校验和运行包解包验证通过。
- 部署回归。统一发现 30 项测试，全部通过。新增检查覆盖包内路径、排除非交付文件和错误架构。安装脚本使用临时公钥证书和模拟 SSH/SCP，验证传输清单包含 6 个更新器文件和证书。首次模拟器将 -i 参数误计入清单，按选项解析后通过。未连接真实主机或触发远程 CI。
- 真实演练。rehearse.py all 通过 HTTPS、两领域业务、限流、清理、角色与商户停机、B 断网、重启、候选版本回退及加密还原。13 个应用 Pod 重建两轮，原数据库实例不变。恢复核对 818 条事件与 818 份签名。Chrome 三种宽度的允许和拒绝结果与预期一致。独立 inspect 再次确认 14 个 Pod 和 17 个网络。
- 工程检查。前端构建和 Vitest 8 项通过。Maven 首轮共享编译目录出现缺类与字节码不一致，9 项失败、1 项错误。隔离的源码副本运行 Spotless 和 verify，320 项通过，无跳过。运行期间工作区另有后端 import 变化，副本与工作区不再相同，未用副本替换本机 JAR。业务测试仅连 agent_trust_test。

## Podman

2026-12-23，dev/dist，本机 macOS ARM64，Podman 6.2.1，rootless Machine 2 核、4 GiB、netavark、cgroup v2。按[运行手册](../deployment/DEMO.md#本机复现)从仓库根执行，包含完整 start 和复用本地产物的 start --built。实际验收用原生 kube play，无 Compose 提供程序。测试仅连接 agent_trust_test，初始化开发环境的 local-db.sh 另有项目库自检。

|检查|实际结果|
|---|---|
|启动与数据保留|从原有 Podman 试验卷切换到 Pod 后，165 条事件保持不变。另建无网络的临时 Pod 与空卷验证首次初始化，数据库与用户为 agent_trust_test、demo_app|
|配置及内存|14 个应用容器均健康、非 root、只读根文件系统，限制合计 3008 MiB。检查 17 个网络、角色挂载和代理回环端口。两轮采样总计 315.83、321.98 MiB，分别包含 2.66、2.55 MiB 基础容器开销，第二轮还原和浏览器检查后另测 313.87 MiB|
|HTTPS|来源、大小、会话隔离、重放、拒绝、预订、限流与两领域过期清理通过。重启后 8 个并发工作线程读 24 次，第二轮中位数 149.2 ms|
|故障与重启|停比价、停商户、断开 B 的派工网分别出现指定角色失败，均 0 订单、0 付款。恢复原链路并重启平台后原报告一致、A 和 B 各一份 MATCH、可新下单|
|版本回退|实际运行包替换首页触发回退。两轮切换各重建 13 个非数据库 Pod，数据库实例不变，原报告、重放、商户对账一致，原任务 1 单、0 付款|
|加密还原|停写后分别加密数据库、身份与商户日志。临时无网络 PostgreSQL 中恢复，事件数和签名数均为 574，身份和商户文件逐项一致|
|工作台|容器 HTTPS 下 Chrome 1440 正常比价允许，390 错选和 320 漏报价拒绝。普通构建、演练构建、Vitest 8 项和本地 Chrome 29 项通过|
|工程回归|Maven Spotless 与 verify 320 项，零失败、零错误、零跳过。Rust fmt、Clippy、7 项测试，更新器 23 项和新增编排测试 5 项通过。运行包结构和两份 SHA256SUMS 校验通过|

首次调试发现额外的空卷覆盖 PostgreSQL 套接字目录，进程无法写入。去掉遮挡后复验空卷与原卷。原生浏览器测试首次因本机 PostgreSQL 随命令退出未启动，将数据库启动和测试放在同一会话后通过。新测试初版把私钥配置的引用次数当作挂载数，已改为核验唯一源路径和只读目标。Vite 仍有超过 500 kB 的包体提示。

连续两次执行 stop 均成功。检查本项目剩余 Pod、容器和网络均为 0，数据库卷、密钥与商户日志仍存在。未连接远程 CI 或线上主机。线上发布控制文件保持原样，本地恢复使用独立的 Podman 脚本。

## 分布式改造复核

2026-12-23，比较本地 main f8eb4b1 和 dev/dist 2a42a44，共 17 次提交、166 个文件。修复说明见 [ADR 0034](../adr/0034-distributed-review.md)。未改已应用迁移和冻结样本。

### 复现与结果

使用下方 DIST-46 的原生验证命令。先执行 `./scripts/local-db.sh start`，后端用 Maven Wrapper，测试连接 PostgreSQL 19.0 的 agent_trust_test。各 JVM 脚本串行运行。

|项目|本轮实测|
|---|---|
|审批、租约和输入类型|修复前专项 21 项失败 6 项。修复后同组 21 项通过，再加入等待期间签名损坏、过期续租和其他标量类型检查。ApprovalRoundTest 7 项、LeaseTest 6 项、EnvelopeTest 4 项通过|
|完整后端|Spotless 和 Maven verify 通过，320 项，失败、错误、跳过均为 0。包含 15 个崩溃点和 3 项付款并发测试|
|慢搜索|池大小 10，32 个并发等待 500 ms，峰值 32，46.24 次/秒，p50 646.12 ms，p95 690.55 ms。独立撤销测试 openOrLocked=0、active=0，撤销 7.365 ms，迟到结果 3 份。单次本机采样|
|跨 JVM|restart、policy、trust、anchor 均通过。另以 target/legacy-5fa9218.jar 验证 31 个旧事件不变。规则变化拦截 3 次，原图 5 份保持不变|
|Rust|新测试复现仅含订单编号也能产生付款提议。修复后 fmt、Clippy、7 项测试和 release 构建通过。amd64、arm64 的 agent 与 merchant 均为静态 Linux ELF|
|原生角色联测|roles-test.py 对照 14 种采购与 5 种排期的两种时长。采购同时比对提议商户、金额、收款方和副作用。逐个停角色，停商户后 A、B、C 各两次 UNKNOWN，无订单、付款或预订。search-test.py 覆盖 10 类异常、查回、签名清单与离线复核。payment-recovery-test.py 验证恢复后 0 自动付款，显式执行并重放后 1 笔付款|
|工作台|锁定安装、Prettier、常规和演练构建、Vitest 8 项、Chrome 29 项通过。Vite 仍报告主包超过 500 kB|
|更新器与打包|模拟缺失服务由重复或未知实例替代，修复前两例未拒绝，修复后更新器共 23 项通过。构建、归档、运行包验证和两份文件校验和通过|

### 容器限制

本轮启动 local.py 时无 docker CLI 和本机套接字，Podman 无可运行虚拟机。独立 docker-compose 5.8.1 配置检查通过。用占位配置核对渲染模型中的 14 个服务、17 个网络、服务身份、只读根文件系统、端口与 3008 MiB 内存上限。另用原生进程调用演练断言，验证比价停机、商户停机、B 停机、平台重启后两份回执和 HTTP 版本拒绝。初次检查发现中继把上游 502 和 404 当作测试断言异常，已改为转发真实状态并重新联测。

未执行本轮真实容器启停、HTTPS、断网、容器内存采样、整套回退、加密还原与容器版浏览器检查。下方 DIST-46 的运行数据为早前记录。未触发远程 CI 或线上发布。

## 后端清理

2026-12-23，dev/dist，本机 PostgreSQL 19.0，业务测试仅连接 agent_trust_test。用 `docker compose --env-file deploy/private/dist46/private/rehearsal/runtime.env -p agent-trust-dist46 -f deploy/host/compose.yaml config --quiet` 检查已有本机演练配置，未启动容器或操作旧卷。

- 运行 `./scripts/local-db.sh start`，在 backend 执行 `./mvnw spotless:apply verify`。隔离旧编译目录后重新构建。Maven 311 项通过，失败、错误、跳过均为 0。检查 JAR，已无 ScenarioRuntime、ResultRecorder 和测试夹具。
- 专项初跑 34 项有 1 项失败，ToolArchitectureTest 将同类私有方法 collect 误判为外部调用。改为精确检查外部准备和派发的调用方后重跑 34 项通过。ToolCoverageIntegrationTest 还验证同一批次不能派发两次。CrashRecoveryTest 15 个退出点通过。
- SearchLoadTest 单次样本，连接池 10，32 个确认各等待 500 ms。峰值 32，总耗时 704.95 ms，45.39 次/秒，p50 657.22 ms，p95 704.18 ms。SlowSearchTest 独立观测 openOrLocked=0，active=0，撤销 9.896 ms，丢弃 3 个迟到结果。未做清理前后性能对比。
- 在 mock-agents 执行 fmt、Clippy、锁定测试和 release 构建，6 项测试通过。串行运行 scripts/ 下的 roles-test.py、search-test.py 和 payment-recovery-test.py。14 个采购场景、5 个排期场景（30 和 60 分钟）的结果与本地一致。平台重启取回原始搜索结果，停掉 C 后两次未知均无订单或付款。付款提议恢复后只有 1 笔订单，显式执行并重放后只有 1 笔付款。
- scripts/ 下的 restart-test.py、policy-test.py、trust-test.py 和 anchor-test.py 通过。另以 `AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 -B scripts/restart-test.py` 复核 31 个旧事件不变。policy-test.py 使用 backend/target/pre-policy.jar。
- 前端锁定安装、构建、Vitest 8 项和 Chrome 29 项通过。Vite 提示主包 599.82 kB。此次未改容器编排和交付流程，未重复容器故障演练、发布构建或远端 CI。

## DIST-46

2026-12-23，在 macOS ARM64、Docker Desktop、Compose v5.8.1 及 cgroup v2 本地验证。实际演练用 agent-trust-dist46，独立容器数据库为 agent_trust_test。本机初始化脚本另有项目库自检，业务测试仅用测试库。未使用线上密钥、域名或服务器。

### 复现

以下命令按当前 [Podman 运行手册](../deployment/DEMO.md#本机复现) 更新，后面的表格保留当时的 Docker 实测数据。在仓库根执行，保留 backend/target/pre-policy.jar。依赖 Maven 生成文件的脚本串行执行。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply verify)
python3 scripts/restart-test.py
python3 scripts/policy-test.py backend/target/pre-policy.jar
python3 scripts/trust-test.py
python3 scripts/anchor-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e && bun run build:demo)
(cd mock-agents && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test && cargo build --release --locked)
python3 -B scripts/roles-test.py
python3 -B scripts/search-test.py
python3 -B scripts/payment-recovery-test.py
python3 -B deploy/build.py --linux arm64
python3 -B deploy/build.py --linux amd64
PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v
python3 -B deploy/local.py start --built
python3 -B deploy/pull/payload.py deploy/bundles/agent-trust-demo.tar.gz
python3 -B deploy/rehearse.py all
(cd frontend && node check-demo.mjs)
python3 -B deploy/local.py stop
```

### 单机容器部署与故障恢复验收

|检查|本地结果|
|---|---|
|单命令启停|start --built 和完整 start 均通过。stop 后本次项目容器数量为零，pgdata 卷仍在。旧演练目录未替换|
|网络、密钥和权限|当时的拓扑脚本对真实 Docker 元数据逐项核对 14 个健康容器、17 个网络、非 root、只读根文件系统、内存上限、角色私钥和公开端口。只有代理绑定 127.0.0.1:8088 和 8443，数据库网络仅含平台及 PostgreSQL|
|Linux 构建和打包|两种架构的 agent 和 merchant 均生成静态 Linux ELF。ARM64 运行包实测启动，运行包解包校验及 SHA256SUMS 两项通过。x86_64 仅交叉构建并核对文件格式|
|停止比价智能体|真实停止 comparisonagent，记录 ComparisonAgent 失败，0 单 0 付款|
|停止模拟商户|A 和 B 各两次失败，0 单 0 付款，重启商户后原清单可查|
|网络断开|断开 B 的派工网络，B 两次失败，0 单 0 付款。恢复连接后可创建新订单|
|重启平台|HTTPS 回归覆盖购买、付款重放、预订、拒绝、会话隔离和过期清理。故障演练重放原订单后仍为 1 单 0 付款，原报告与商户清单一致|
|版本回退|同一运行包构造首页异常的候选版本，真实调用本机 Compose 重建和更新器切换逻辑。13 个应用容器 ID 各变化两次，PostgreSQL ID 不变，恢复原首页、报告和商户清单，失败版本隔离|
|备份和恢复|本地临时证书加密，平台密钥、角色私钥、公钥集合、读取凭据和商户日志还原后逐项比较。无网络的临时 PostgreSQL 19 还原 166 条事件，全部带签名|
|CI 和回退保护|22 项 Python 更新器测试通过。覆盖错误架构、缺少程序、控制文件变化、内存门槛、迁移、回退失败与中断。CI 客户端在临时 PostgreSQL 19 容器实测查询、导出和还原。用历史提交 4157083 构建旧 JAR 后升级复验通过|

### 内存与完整回归

在两领域成功后，8 个并发读者完成 24 次读取，再采样所有容器。初次采样合计 358.42 MiB，各容器峰值之和 466.26 MiB。回退后再跑故障演练，分别为 336.73 和 451.66 MiB。计数含容器文件缓存，不含宿主机和 Docker 自身开销。各峰值可能出现在不同时刻。容器上限合计 3008 MiB，按目标 4 GiB 预算保留十个独立角色。Docker Desktop 虚拟机约有 16 GiB 可用总内存，本次没有在真实目标机测容量。

- 后端 310 项通过，失败、错误、跳过均为 0。Spotless、Rust 格式和 Clippy 通过，Rust 6 项通过。四 JVM 重启、旧版升级、换钥、锚点回退、角色停机、独立商户和付款提议恢复通过。
- 前端冻结安装、普通和 demo 构建、Vitest 8 项、Chrome 29 项通过。打包版 Chrome 1440、390、320 像素分别为 ALLOW、DENY、DENY。第二轮 HTTPS 24 次读取中位数 79.6 ms。Vite 仍提示主包超过 500 kB，Flyway 提示验证至 PostgreSQL 18。
- 初始 Docker Desktop 未运行，启动本机引擎后通过。首次更新器单测因只读沙箱不能创建临时目录失败，转到可写临时目录后通过。GitHub Actions 只做工作流静态核对和本地等价检查，未触发远程发布、真实主机更新或跨机故障实验。

[运行手册](../deployment/DEMO.md) · [设计决策](../adr/0032-single-host-compose.md) · [练习](../learning/32-single-host-compose.md)

## DIST-45

2026-12-23，dev/dist，macOS arm64、Java 25.0.2、Rust 1.100.1、PostgreSQL 19、Bun。本机启动脚本带项目库自检，业务测试只使用 agent_trust_test。保留原有 backend/target/pre-policy.jar。各角色先运行 Rust 检查、Java 专项和独立进程实验再提交，最后按下列命令完整回归。专项与全量计数有重叠。

```sh
./scripts/local-db.sh start
(cd mock-agents && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test && cargo build --release --locked)
(cd backend && ./mvnw spotless:apply verify)
python3 -B scripts/roles-test.py
python3 -B scripts/search-test.py
python3 -B scripts/payment-recovery-test.py
python3 scripts/restart-test.py
python3 scripts/policy-test.py backend/target/pre-policy.jar
python3 scripts/trust-test.py
python3 scripts/anchor-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
```

### 独立提交和验收

|提交|范围|本次专项与实测|
|---|---|---|
|ac53c4d|比价|Java 5 项。对照 14 个采购场景。未知编号 UNKNOWN_QUOTE、错误结构 INVALID_AGENT_RESULT、超时 RESULT_UNKNOWN 都没有订单或付款|
|fa4215c|规划|Java 5 项。规划服务停止时无订单或付款，正常结果与本地一致|
|89bd186|下单提议|Java 5 项。平台仅写一次下单申请，停掉角色后零订单|
|e8d6a32|付款提议|Java 5 项。停机时只保留已有 ALLOW 对应的一笔订单，0 付款，重放不重复下单|
|375876a|先拆排期事务|Java 65 项。独立 NOWAIT 取得任务锁，等待日历时主池借出 0，撤销后两个迟到摘要、零预订。接管后同参重放仅一笔预订|
|e93fd75|排期|Java 65 项。5 种会议场景分别测 30 和 60 分钟，与本地一致。停掉选时进程零预订|
|757b86d|预订提议|Java 32 项。平台记录一份预订申请，停掉提议进程零预订|
|bba094e|日历|Java 66 项。独立进程服务每位参会人。停机时三人各两次 UNKNOWN，零预订|

[角色实验](../../scripts/roles-test.py) 先后使用 local 和 remote 平台比较 14 个采购场景的首次裁决、补充确认与付款原因，以及 5 种排期输入在两种时长下的裁决、原因、失败码、时段和台账。十个角色逐个停止再恢复，含 A、B、C 三个搜索角色。逐次核对实际订单、付款和预订。仅公钥进程核实两个领域的执行结果；缓存预热后分别改动比价与日历原始响应字节，均拒绝可信结论。

[付款提议中断实验](../../scripts/payment-recovery-test.py) 在真实付款角色已返回、中继尚未交付时检查 NOWAIT，再强制终止本次测试平台。此时 AUTHORIZED，1 单、0 付款、1 裁决、1 等待项。新 JVM 等待原租约到期，一次 GET 查回原提议，仅追加 PAY 申请，重放后仍然 0 付款。显式执行再重放，最终 1 单、1 付款、2 裁决。

[商户实验](../../scripts/search-test.py) 仍覆盖四类对账、10 个拒收输入、商户重启、搜索响应丢失、平台重启、停掉 C 和离线验签。原验收把 agent_exchanges 行数视作搜索次数。现在按派工角色精确统计三次搜索与审批前后共六次搜索，另查新增角色的签名字段和原文。日历联测初次复验误用了停机事件覆盖原订单变量，分离变量后重新通过。旧长事务断言的变更见 [ADR 0031](../adr/0031-remote-roles.md)。

### 最终结果和限制

- Maven 310 项，失败、错误和跳过均为 0。Spotless、Rust 格式、Clippy、锁定 release 构建通过，Rust 6 项通过。冻结安装、前端构建、Vitest 8 项和 Chrome 29 项通过。Flyway 提示最高验证至 PostgreSQL 18，Vite 主包 599.82 kB 超过提示线。
- 四 JVM 复验 27 事件和 42 边。旧 JAR 升级后五份图未变、三处 RULES_CHANGED、两次撤销。换钥、锚点发布、回退和热读拒绝旧付款全部通过。另用改动前保存的 DIST-44 平台和搜索程序生成规则 4 的采购 RETRY_A 与排期规则 1 的正常预订，新平台同参重放、仅公钥核实 COMMITTED，图均未变，原待付款返回 409 RULES_CHANGED。
- 在角色实验停机前各采样一次 RSS，单位 KiB。搜索 A、B、C 为 3584、3616、3584，比价 3408、规划 3344、下单 3344、付款 3296、排期 3216、预订 3120、日历 3568。商户另一次联测采样 4016。未测峰值、跨机、真实日历、真实支付、容器化或部署。

## DIST-44

2026-12-23，本机 macOS arm64、Java 25.0.2、PostgreSQL 19.0、Rust 1.100.1。业务测试仅使用 agent_trust_test。项目启动脚本另有项目库自检。保留 backend/target/pre-policy.jar。以下从仓库根运行，Maven 和使用其产物的脚本串行。

```sh
./scripts/local-db.sh start
(cd mock-agents && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test && cargo build --release --locked)
(cd backend && ./mvnw spotless:apply verify)
python3 -B scripts/search-test.py
python3 scripts/restart-test.py
python3 scripts/policy-test.py backend/target/pre-policy.jar
python3 scripts/trust-test.py
python3 scripts/anchor-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
```

### 商户回执和对账

[真实进程实验](../../scripts/search-test.py) 启动独立 Java 平台、三个 Rust 搜索角色和一个 Rust 商户，使用临时密钥、独立测试 schema 和本地回环 HTTP。[商户测试夹具](../../scripts/merchant_fixture.py) 在每次成功对账前后逐项比较原证据图。

|验收|方法和实测|
|---|---|
|独立报价|三种角色公钥与商户公钥分别核实。三个有效 INGEST 均为 TRUSTED_TOOL，带回执摘要和商户密钥标识。原三个尝试均为 MATCH，次数各 1|
|搜索进程改价|中继用 B 的测试私钥签署改价结果，平台返回 MERCHANT_CONTENT，B 为 CONTENT_MISMATCH，0 单 0 付款|
|伪造、挪用、缺失回执|分别为 MERCHANT_INVALID、MERCHANT_BINDING、MERCHANT_RECEIPT_MISSING。三种情况均拒绝并保留证据，0 单 0 付款|
|直接查询|空 JSON 400，非平台签名 401，错误动作、工具、请求摘要、商品或过期 403。逐字节核实日志未追加。未提供清单凭据 401，其他持有者对账 404|
|平台漏记|用临时平台私钥为同一任务签发一份额外派工并单独交给商户。对账返回 1 条 PLATFORM_MISSING，另外 3 条仍一致|
|重复和重启|相同派工在商户重启前查两次，重启后再查一次，响应字节相同，次数 3。同一尝试改内容 409，不增加计数|
|商户漏记|同一测试商户改用空日志返回 3 条 MERCHANT_MISSING，切回原文件后结论恢复。商户不可达时返回 502，不伪造缺失结论|
|清单防转用|MerchantClientTest 拒绝其他任务、旧随机数、错误签名域和重复尝试。AgentKeysTest 检查公钥不可跨角色复用|
|离线重建|停止所有角色和商户后，只有角色公钥而缺商户公钥时报告 INVALID。提供齐全公钥后报告相同。热缓存下修改原始信封后报告 INVALID、执行 UNKNOWN|
|旧证据|额外用本地保留的 DIST-43 JAR 和搜索程序生成规则 3 的 RETRY_A 订单。规则 4 平台原样重放，仅公钥进程核实 COMMITTED，旧图逐项相同，旧付款返回 409 RULES_CHANGED|

14 个远程采购场景、两个补充确认结果及 10 种拒收用例均通过。平台断线后通过 GET 取回原响应，终止平台 JVM 后恢复原三次尝试，无重派。关闭 C 后任务 FAILED，0 单 0 付款。故障注入后单次 RSS 采样为 A 3776 KiB、B 3696 KiB、C 3696 KiB、商户 4000 KiB，不代表峰值。

### 完整回归

- Maven 308 项通过，零失败、零错误、零跳过，含 15 个 JVM 退出点，Spotless 通过。Rust 格式和 Clippy 通过，3 项协议测试和 2 项商户测试通过，锁定 release 构建成功。
- 四 JVM 复验 27 事件 42 边。旧 JAR 升级后 5 份图不变、3 处 RULES_CHANGED、2 次撤销。换钥、并发锚点发布、回退和热读拒绝旧付款均通过。
- 冻结安装、前端构建、Vitest 8 项和 Chrome 29 项通过。Flyway 仍提示验证至 PostgreSQL 18，Vite 提示主包 599.82 kB。
- 首次专项遇到编译产物缺类，隔离输出并用 Maven 串行重编后通过。拆出测试派工生成函数时遗留两个局部变量引用，修正后完整重跑。未修改冻结样本或已应用的迁移。未进行跨机、容器、真实商户或部署验证。

[设计和限制](../adr/0030-merchant-reconciliation.md) · [学习实验](../learning/30-merchant-reconciliation.md)

## DIST-43

2026-12-23，macOS arm64、PostgreSQL 19.0、Java 25.0.2、Rust 1.100.1。只用项目测试库 agent_trust_test。启动脚本另含项目库自检。执行命令从仓库根开始，Maven 与依赖其输出的脚本串行。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply verify)
(cd mock-agents && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test && cargo build --release --locked)
python3 -B scripts/search-test.py
python3 scripts/restart-test.py
python3 scripts/policy-test.py backend/target/pre-policy.jar
python3 scripts/trust-test.py
python3 scripts/anchor-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
```

### 独立进程验收

[测试脚本](../../scripts/search-test.py) 启动三个独立的 Rust release 进程和临时平台，使用独立密钥、临时 schema 和真实 HTTP。B 经测试中继注入故障，A 和 C 直接连接。联测完成后只清理这些临时资源。

|验收项|覆盖与结果|
|---|---|
|补充确认拆分|ApprovalRoundTest 等待搜索时主池借出连接 0。撤销版本 2 后 0 单 0 付款。有效租约 IN_FLIGHT，过期后拒绝错误摘要，原参接管后 1 单。原 ApprovalIntegrationTest 6 项通过|
|跨语言样例|EnvelopeTest、protocol 的 shared_raw_bytes 读取同一份带换行的中文原始字节。类型替换、错误公钥和篡改均拒绝。AgentKeysTest 检查缺失、角色重用、归档和平台密钥混用|
|三个角色|各自签名且三个 keyId 不同，主链标 AGENT_GENERATED。远程运行全部 14 种采购输入，覆盖两种审批、查询越权、重规划、重试与付款偏移|
|派工约束|同一有效派工再次 POST 和 GET 均返回首次字节。冲突 409，未知尝试 404，错误签名或签名域 401，错误接收方、摘要或过期 403，超大请求 413|
|拒收证据|重放、冒充、类型替换、篡改、过期、有效签名改价、票据摘要替换共 7 例，每例产生 1 条 FAILURE，原文入库、签名事件含摘要，均无订单和付款|
|断线和重启|丢弃 B 的 POST 响应后通过 GET 找回，无 RETRY。另一轮确认在已有 3 条 PENDING 时独立 NOWAIT 取得任务锁，强制退出测试平台。重启后等待原租约自然过期，取回原三次尝试，无重派，1 单|
|单角色停机|关闭 C 后 C 两次结果 UNKNOWN，任务 FAILED，直接查库确认 0 单 0 付款，无本地回退|
|跨 JVM 复验|停止全部 Rust 进程后，仅公钥读者缺少角色公钥时返回 INVALID。提供公钥后报告相同，恢复的订单也是 COMMITTED。缓存预热后在隔离库给原始信封末尾追加空格，复验 INVALID，执行 UNKNOWN|

进程驻留内存由 `ps -o rss=` 在完成场景及故障注入后各采样一次。A 为 3440 KiB，B 为 3392 KiB，C 为 3312 KiB。该数值不是峰值，不含 JVM、数据库或测试中继。

### 回归与问题记录

- 本地编译目录混入其他编译器的枚举辅助数组，原工具依赖断言失败。隔离生成目录后用 javac 重编。新增的远程适配器单独限定依赖，含原始字节数组。保留本地工具的原限制。首次完整回归 307 项中 1 项失败，原因是 PlatformKeys 的通用字节验签额外暴露一次公开调用。改为私有实现与专用验票入口后 17 项专项通过，原历史读取次数断言未改。
- 最终 Maven 307 项通过，失败、错误、跳过均为 0，Spotless 通过。15 个 JVM 崩溃点和冻结样本全部通过。默认 local 连接池回归观测到 32 个同时等待、零打开事务和任务锁，搜索中撤销 7.774 ms。
- 四 JVM 复验 27 事件 42 边，公钥只读复验通过。pre-policy.jar 升级后五份图未变，三次 RULES_CHANGED，两次撤销。换钥、并发锚点发布、回退与热读者拒绝旧付款全部通过。
- Rust 格式和 Clippy 通过，3 项测试通过。前端冻结安装和构建通过，Vitest 8 项、Chrome 29 项通过。Vite 提示 599.82 kB 主包，Flyway 提示验证范围至 PostgreSQL 18。
- [运行与限制](../../mock-agents/README.md) · [设计](../adr/0029-remote-search.md) · [学习实验](../learning/29-remote-search.md)

## DIST-42

2026-12-22，main f8eb4b1，macOS、JDK 25.0.2、PostgreSQL 19.0、Bun 1.4.5。本地启动脚本包含项目库自检，测试仅使用 agent_trust_test。以下都从项目根运行，Maven 构建串行，保留 target/pre-policy.jar。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply verify)
python3 scripts/restart-test.py
python3 scripts/policy-test.py backend/target/pre-policy.jar
python3 scripts/trust-test.py
python3 scripts/anchor-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
(cd backend && ./mvnw spotless:apply -Dtest=SearchLoadTest verify)
```

### 负载测量

SearchLoadTest.poolPressure 同时发起 32 个不同任务的确认。每个任务查两家，A 等待 500 ms，B 立即返回。主池上限 10，独立审计池上限 2。第十个 A 进入时并发读取用户任务列表和撤销一笔已下单对照任务，核实其付款被拒绝。仅计确认方法耗时，批次吞吐为 32 除以批次秒数，P50、P95 取升序第 16、31 项。每版各一次独立运行，读和撤销各一次。无 HTTP 和任务提交耗时，不能外推线上容量。

|版本|同时等待峰值|批次 ms|确认/秒|P50 ms|P95 ms|最大 ms|读 ms|撤销 ms|
|---|---:|---:|---:|---:|---:|---:|---:|---:|
|改动前|10|2308.39|13.86|1170.87|2306.90|2306.90|1698.99|1700.01|
|DIST-42|32|731.68|43.74|662.55|729.93|729.95|44.87|45.47|

两版均完成 32 个确认，读取和撤销均成功。基线只加入测量夹具，测量后增加峰值和场景断言。重测原版时在独立的 f8eb4b1 检出中复用 SearchLoadTest，峰值断言会按设计失败，指标在断言之前输出。建议在 agent_trust_test 的独立 schema 先测旧版再跑 V12。

### 采购首次确认短事务验收

|场景|测试与检查结果|
|---|---|
|等待时释放连接与行锁|SlowSearchTest.revokeDuringSearch 按应用名查 pg_stat_activity 与 pg_locks，打开事务或任务锁命中 0，Hikari 主池借出 0，独立 FOR UPDATE NOWAIT 成功|
|搜索中撤销|同一测试撤销 7.134 ms，3 条派工取消并记录摘要、时间与原因。迟到后主图不变，0 单 0 付款。ConfirmationHttpTest 通过 MVC 断言 409 IN_FLIGHT 与 409 REVOKED|
|两种提交顺序|RevocationRaceTest.race 由独立连接排队，两种顺序各 4 次。撤销先提交 0 单，下单先提交保留 1 单，付款均为 0。orderWinsBeforeRevocation 另 4 次核对后续 DENIED|
|32 个慢确认|见上表，真实数据库和生产确认入口，无外层事务|
|8 个同参确认|LeaseTest.concurrentConfirmations 仅 3 次商户搜索，1 个执行者，7 个重放，除 replay 外结果一致，1 单 0 付款|
|租约过期|LeaseTest.staleOwnerCannotCommit 强制过期后接管，原执行者 409，历史不变。ordinaryDuplicateWaitsForDatabaseExpiry 自然等待 12130.80 ms，原三次 UNKNOWN，重试共三次，仅 1 单。inconsistentDispatchRejected 拒绝被替换摘要|
|进程中断|CrashRecoveryTest 15 个退出点，每次写入进程 halt、仅公钥只读检查、独立进程重放。首次派工、重试、重规划、接管、撤销、迟到诊断和失败完成全部覆盖。确认恢复最多 1 单，无付款。既有付款崩溃用例另验证同一申请只付款一次|
|再次未知|LeaseTest.unknownTwiceStops 三家共六条 FAILURE/RESULT_UNKNOWN，toolStatus 全为 UNKNOWN，任务 FAILED，可重放，0 单 0 付款。RETRY_COMMITTED 还覆盖超时后重试未知|
|采购演示|SearchLoadTest.scenarios 逐项比较 14 个枚举输入的首次裁决、付款裁决、原因和实际台账金额，基线与新输出一致。正常、重试和重规划均为 48600 分|
|排期和补充确认|四组 scheduling 测试共 43 项，ApprovalIntegrationTest 6 项，另有跨进程版本复验|

### 运行记录

- 改前 verify 完成全部原有 276 项测试，零失败、错误和跳过。末尾 Spotless 检出并行编写的基准夹具格式，格式化后单跑基准 2 项和 Spotless 通过。先写的反例在旧实现观察到 PENDING_CONFIRMATION、峰值 10、缺租约列以及规划仍未完成。崩溃反例首次运行使用首错停止，后续完整回归不跳过。
- 中途 target 混有不同编译器的 class，出现缺类、JUnit 发现失败和工具常量池断言失败。将 classes 和 test-classes 移至 target 下的保留目录后使用 Maven javac 重新编译，未修改架构断言。重试提交点首次触发了旧报价顺序假设，逐项修订理由见 [ADR 0028](../adr/0028-short-transactions.md)。
- 最终 Maven 303 项，失败、错误和跳过均为 0，Spotless 通过，包含十组冻结历史、付款并发与 V12。派工索引实测见[执行计划](../database/DATABASE_DESIGN.md#v12)。
- 四 JVM 复验 27 事件 42 边。pre-policy.jar 升级后五份图未变、三处 RULES_CHANGED、两次撤销。另用改前 V11 JAR 生成 RETRY_A 订单并迁移至 V12，原结果可重放，图未变，旧任务确认和付款都被 RULES_CHANGED 拒绝。换钥、锚点并发发布、清单回退、数据库回退和热读拒绝均通过。
- 前端冻结安装与构建通过，Vitest 8 项、Chrome 29 项通过。Flyway 提示最高验证至 PostgreSQL 18，Vite 主包 599.82 kB 超过 500 kB 提示线。DIST-42 的本地检查全部执行。未做跨机器、真实商户、模型、线上容量或发布验证。

## OPS-35

2026-12-21，执行当时的更新器测试集，18 项通过。覆盖来源、重定向、摘要、归档边界、重复与过期发布、备份失败、迁移、回滚和暂停。两份安装脚本通过 bash -n，使用临时证书和模拟 SSH/SCP 核对导出的公钥证书。工作流 YAML 解析通过。前端冻结安装、标准和 demo 构建、Vitest 8 项通过，仍有大分块提示。临时目录使用原有 JAR 和本轮 demo 构建执行 package.sh、bundle.py 与 payload.py，运行包验证通过。

真实库启动遇到已有共享内存占用，未清理现有进程。后端 `./mvnw verify` 遇到 PostgreSQL 连接被禁止，214 项中 8 项失败、188 项错误、0 跳过。Docker 套接字无访问权限。未验证真实 Actions 上传下载、定时器、线上切换或故障恢复。首次启用见[手册](../deployment/PULL.md)。

## OPS-34

2026-12-21，核对 Lightsail 规则，SSH 仅放行当前出口的单个 IPv4 地址，网页端口 80、443 保持原规则。更换后用固定的主机公钥验证两次独立 SSH 登录。云端 app.jar、compose.yaml、Caddyfile 和 domain.py 的 SHA-256 与本机既有发布文件一致。对外域名 HTTPS 返回 200，证书验证通过。未重新部署容器，未将私钥或个人出口地址写入版本库。

## OPS-33

2026-12-20，Namecheap 两台权威服务器及 Google、Cloudflare、Quad9 的 A 记录均指向工作台固定 IP。通过公共 DoH 严格校验证书，首页和匿名 API 返回 200。域名 HTTP 308、旧 IP 页面 302、管理入口 404。无效编号的只读重建请求在新 Origin 下进入参数校验并返回 400，旧 Origin 返回 403。没有写入线上任务。首次检查时本机解析器仍缓存 NXDOMAIN，临时 Chrome 指定已核实的 A 记录，1440 和 390 像素下工作台及流程预览均可见。

## DEPLOY-27

2026-12-20，[复现步骤](../deployment/DEMO.md)。本机 Java 25、PostgreSQL 19，Maven 214 项，失败、错误、跳过均为零，Spotless 通过。跨四个 JVM 重建和仅公钥复验通过。Bun 冻结锁文件安装、两种构建、Prettier、Vitest 8 项、Chrome 20 项通过。Flyway 提示只验证至 PostgreSQL 18，Vite 提示主要脚本超过 500 kB。

- Docker 隔离测试栈只连接 agent_trust_test。HTTPS 校验、跨来源 403、过大请求 413、越权读取和执行 404、重复模拟付款、错选拒绝、预订、重启后重建、伪造地址头仍返回 429 均通过。将测试采购和排期任务回拨至 25 小时前后完整删除，未过期任务仍可核验。
- 8 个工作线程读取同一份报告 24 次，最后一次本机演练 HTTPS 中位数 51.7 ms。仅为本机样本，不代表云上延迟或吞吐。演练备份解密后恢复至独立无网络容器，160 个事件和 160 个签名，密钥文件逐字节一致。未模拟整机故障。
- V10 查询 `SELECT id FROM tasks WHERE created_at < now() - interval '24 hours' ORDER BY created_at,id LIMIT 100 FOR UPDATE SKIP LOCKED`。真实 EXPLAIN (ANALYZE, BUFFERS) 在小表使用顺序扫描；在演练事务中追加 10000 行、按分钟分散创建时间并 ANALYZE 后为 `Limit → LockRows → Index Scan using tasks_expiry_idx`，100 行，shared hit=104，执行 0.046 ms，已回滚。时间和 ID 组合支持有界顺序取数。
- 首次浏览器检查误把最新待付款申请预期为已允许下单。修正为先核对付款尚未执行，再选下单申请重建。1440、390、320 像素键盘进入三个案例分别得到 ALLOW、DENY、DENY，没有自动付款。格式检查的换行问题经 Prettier 修正后复验。
- 公网首次 ACME 订单等待授权，Caddy 自动重试成功。独立客户端校验受信 IP 证书、HTTP 308、HTTPS 200、匿名任务列表为空、Actuator 404，Chrome 在 1440、390 像素验证首页和预览。线上没有写入业务测试任务。远端 CI、全网线路、长期压测和自动续期未验证。

## REFACTOR-21

2026-12-18，PostgreSQL 19，业务测试仅连接 agent_trust_test。复现命令从项目根目录开始。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
python3 scripts/restart-test.py
(cd frontend && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run test && bun run test:e2e)
git ls-files backend/src frontend/src frontend/e2e frontend/*.config.ts scripts docs/database | grep -E '\.(java|tsx?|css|sql|py|sh)$' | xargs wc -l | sort -rn | head
```

- Maven 160 项通过，失败、错误、跳过均为 0，Spotless 通过。保留原支付并发和六处进程崩溃断言。四进程重启通过，标准付款 27 事件、42 条边。额外使用本机旧构建 `AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 scripts/restart-test.py`，隔离 schema 内的旧图 31 个事件保持一致。
- 前端首次类型检查发现将页面分支条件移入 Hook 后，TypeScript 无法确认任务存在。改为仅在已选择且无需确认的任务上构造工具栏参数。复跑格式、构建、Vitest 8 项、Chrome 20 项均通过，覆盖浅色和石墨、窄屏、键盘、错配响应及付款重建。手机场景使用 Chrome 模拟。Vite 仍提示主包 589.97 kB 超过 500 kB。
- 比较 a4acafe 及重构后的自有样式。按入口顺序展开本地导入，忽略空白并合并拆开的相邻同条件媒体查询后，规则序列一致。拆分原则见 [ADR 0012](../adr/0012-module-boundaries.md)。

## RECOVERY-20

2026-12-18。使用 PostgreSQL 19.0 的 agent_trust_test，V6 升至 V7。未迁移开发库。仓库根目录复现。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=CallJournalIntegrationTest,CrashRecoveryTest test)
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
python3 scripts/restart-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
```

在 [RECOVERY-19](#recovery-19) 的六个退出点增加公钥读者断言。下表为两家商户场景的实际结果，统计时尚未重试付款。

|退出点|开始记录|INCOMPLETE|主链事件|已付款笔数|
|---|---:|---:|---:|---:|
|AUTHORIZED|0|0|1|0|
|IN_TOOL|3|3|1|0|
|QUOTES_RETURNED|3|3|1|0|
|PAYMENT_VERDICT|6|0|25|0|
|BEFORE_COMMIT|6|0|25|0|
|AFTER_COMMIT|6|0|27|1|

[调用日志测试](../../backend/src/test/java/com/agenttrust/recovery/CallJournalIntegrationTest.java)和[完整性测试](../../backend/src/test/java/com/agenttrust/recovery/CallIntegrityIntegrationTest.java) 共 10 项。主连接池被业务占满时独立提交仍成功。排期回调等待期间可见两条未完成记录，主链只有 ROOT。回调释放后四条调用完成。两次确认回滚再成功，18 次尝试中 12 次仍未完成，只有一个订单。另测 RETRY、重新规划、跨主体访问、失败日历、篡改逻辑键、开始签名和主链签名、重复尝试约束及新建任务整体回滚。原线程中断回归增加四条未完成记录的断言。

- 初次编译补齐 CallJournal 导入、排期测试构造参数，并消除 AUTHORIZED 同名枚举歧义。故意构造重复 ACCEPT 的反例只在该测试夹具内模拟日志写入器，以继续验证历史签名合法但结构错误的主链。真实库另测拒绝重复插入。
- 首次专项运行的六项崩溃实验通过，另八项在初始化时出错。主池上限设为一条时 Flyway 获取第二条连接超时。调整为两条，启动后主动保留一条并让确认事务占用另一条，另加并行读者用例，新增十项全部通过。
- Spotless 及 Maven verify 共 160 项，失败、错误和跳过均为 0。四进程脚本验证 calls 接口跨主体 404、公钥重建、付款前后调用不变和换版键隔离。另以 `AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 scripts/restart-test.py` 在测试库临时 schema 演练，旧图 31 个事件保持原样，调用列表为空，完成后清理该 schema。旧 JAR 为本机已有构建产物。
- 工作台构建、Vitest 8/8 和 Chrome 20/20 通过。Vite 仍提示主包 588.97 kB 超过 500 kB，Flyway 提示 PostgreSQL 已验证版本上限为 18。未测自动续跑、数据库崩溃、外部工具和生产负载。

## RECOVERY-19

2026-12-18，JDK 25.0.2、PostgreSQL 19.0。项目根目录执行以下命令，专项测试也包含在 Maven verify 中。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=CrashRecoveryTest test)
```

[CrashRecoveryTest](../../backend/src/test/java/com/agenttrust/recovery/CrashRecoveryTest.java) 每例启动一个写入 JVM 和一个独立只读 JVM。三组付款各加一个重试 JVM，共 15 个子进程。测试只连 agent_trust_test，使用随机主体、独立临时 Ed25519 密钥和两家商户的本地采购样例。保留测试库中各自提交的任务，复跑不复用主体。标准输出可按 `RECOVERY-19` 过滤。

|退出点|实际触发条件|复验时的事件数 / 授权数 / 付款数|重建与重试实测|
|---|---|---|---|
|AUTHORIZED|AUTHORIZE 和边已写入|1 / 0 / 0|仅 ROOT，PARTIAL|
|IN_TOOL|商户 A 的模拟查询进入虚拟线程回调|1 / 0 / 0|仅 ROOT，PARTIAL|
|QUOTES_RETURNED|同事务读到 A 和 B 两条报价 RETURN|1 / 0 / 0|仅 ROOT，PARTIAL|
|PAYMENT_VERDICT|PAY 的 ALLOW 裁决与签名已写入，付款行尚不存在|25 / 1 / 0|PROPOSED，重试首次付款，replay=false|
|BEFORE_COMMIT|事务提交前已查到一笔付款，回执与签名结果一致|25 / 1 / 0|PROPOSED，重试首次付款，replay=false|
|AFTER_COMMIT|提交成功后、事务代理返回前|27 / 1 / 1|COMMITTED，重试返回原回执，replay=true|

[注入器](../../backend/src/test/java/com/agenttrust/recovery/CrashPoint.java) 先执行真实 SQL，在指定回调中直接停止写入 JVM。工具场景通过 ScenarioRuntime 的目录函数注入，在 TransactionTemplate 内执行相同的确认和并行查询。所有退出点按独立退出码验收，单个 JVM 超时 60 秒则失败。父进程不终止数据库，也不以固定延时猜测崩溃位置。

[复验进程](../../backend/src/test/java/com/agenttrust/recovery/RecoveryProcess.java) 关闭 Flyway，仅配置公钥。连接和可重复读事务均检查数据库名称及 `SHOW transaction_read_only`。确认中断后任务仍待确认，内部 TraceReconstructor 对 ROOT 验签并报告缺 AUTHORIZE 和 EXEC_REQ，公开接口未增加 ROOT 入口。三组付款已有一笔订单，TraceService.review 均重建出 COMPLETE 和历史 ALLOW。前两组原付款裁决 ABSENT，最后一组 VERIFIED。独立写进程重试后均恰有一笔付款，申请报告不变，已提交的重放也未改变事件、边或裁决。

### 失败记录和范围

- 首轮 6 项失败。五项在复验前发现仅设 Hikari 只读时，自动提交连接上的 `SHOW transaction_read_only` 为 off。实验复验连接增加 `readOnlyMode=always`。工具场景误从计划输出取商品编号，在进入工具前抛出空指针，改由 ScenarioRuntime 按授权读取参数。修正后专项 6/6 通过，随后增加两份报价断言及只读快照检查。
- 本机 `./mvnw spotless:apply` 与 `./mvnw verify` 通过，150 项，失败、错误和跳过均为 0。Flyway 提示已验证的 PostgreSQL 版本上限为 18。
- `python3 scripts/restart-test.py` 四进程回归通过，标准采购 27 事件、42 条边。前端 `bun install --frozen-lockfile`、`bun run build`、`bun run test` 和 `bun run test:e2e` 通过，Vitest 8/8、Chrome 20/20。Vite 仍提示主包 588.97 kB 超过 500 kB。
- 故障发生在应用 JVM。提交后退出模拟服务调用未返回，未注入网络故障或数据库断电。未实现自动恢复、外部付款或未提交调用的持久化。[实验决策](../adr/0010-crash-experiment.md) · [源码导读](../learning/15-crash-recovery.md)

## REFACTOR-18

2026-12-18，业务测试仅连接 PostgreSQL 19 的 agent_trust_test。仓库根目录复现。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
python3 scripts/restart-test.py
(cd frontend && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run test && bun run test:e2e)
```

- Maven 和 Spotless 通过。原 target 留有已移除的 DiagnosticIntegrationTest 旧报告，另用仅含 pom.xml、src 的临时目录全新构建，确认 144 项，失败、错误和跳过均为 0。原 EvidenceIntegrationTest 的 18 个方法体与拆分前一致，参数化展开后分别为血缘与归因 9、采集 5、历史 8、执行 8。四进程重建验证授权换版、遗漏、失败和仅公钥只读重建。本次未重做旧版迁移演练。
- 样式按入口顺序展开，忽略空行后与拆分前规则一致。前端安装未变更依赖，格式、构建、Vitest 8/8、Chrome 20/20 通过。主 JS 588.97 kB，gzip 185.77 kB，Vite 仍提示超过 500 kB。手机使用 Chrome 模拟，未做真机测试。
- 首轮 Chrome 19/20。新增排期测试在表单切换期间用通用选择器匹配到参会人和会议时长两个控件。改为按“模拟输入”的按钮名称定位后重跑全部通过。另一个新增用例模拟不同任务的重建响应，检查错配提示、待核验和刷新恢复。

## UI-17

2026-12-18。按 README 启动项目数据库后，后端 `./mvnw verify` 通过 144 项，零跳过。前端 `bun install --frozen-lockfile` 未变更依赖，`bun run prettier --check src e2e`、`bun run build`、`bun run test` 和 `bun run test:e2e` 通过。Vitest 7/7，Chrome 18/18。业务测试使用 agent_trust_test。Vite 仍提示主包超过 500 kB，本次主 JS 587.76 kB，gzip 185.30 kB。

- 在已有流程中断言浏览器实际颜色。检查白色侧栏、蓝色主按钮和选中节点、黄色待授权与人工确认、红色拦截和黄色旁支、绿色已付款与 ALLOW。待执行与预订待核验均为中性色。从石墨切回浅色，选中事件和裁决保持不变。
- 按 UI-16 的方法用 Hallmark 检查本地测试服务 5175 端口。0 FAIL、2 WARN。375px 和 1440px 下分别提示 36 × 40 和 36 × 36 的图标按钮，截图核对后保留原尺寸。移动端为 Chrome 模拟，未做真机或屏幕阅读器测试。

## UI-16

2026-12-18。在项目目录安装 Hallmark 2.0.0，核对 50 个主题的说明和参考图，借鉴 Console 的 graphite 色阶。前端依赖锁文件未变。执行 `bun install --frozen-lockfile`、`bun run prettier --check src e2e`、`bun run build`、`bun run test` 和 `bun run test:e2e`，Vitest 7/7，Chrome 18/18。主 JS 587.83 kB，gzip 185.30 kB，仍有 Vite 体积提示。后端 `./mvnw verify` 144 项通过，零跳过。业务测试只用 agent_trust_test。

- 新增桌面和窄屏主题测试。键盘切换、刷新恢复、选中事件与裁决不变、连线换色、320px 下禁止本地存储和抽屉开关均通过。
- 首次构建发现 HeroUI Button 不支持 title 属性，改用可见文案和 aria-label。首轮截图发现 React Flow 内置 light 类会覆盖外层主题，节点和工具栏出现反色。修复继承后加入实际计算样式断言。
- Hallmark sloplint 使用 app 范围检查前端源码和本地默认浅色首页。初次预算框边界对比度低于工具要求，调整后为 0 FAIL、0 REFLEX、3 WARN。两项提示将导航图标按钮视作内容槽，另一项比较导航文字与白色面板。截图确认按钮为紧凑控件，导航文字实际位于深色背景上。石墨主题另以 Chrome 截图和断言检查。未进行真机或屏幕阅读器测试。
- 复现依赖仅存于本机的 `.agents` 目录，在项目根运行 `node .agents/skills/hallmark/scripts/sloplint.mjs frontend/src --scope app --genre modern-minimal --render --url http://127.0.0.1:5173/`，需已启动本机工作台、Chrome 和可解析的 puppeteer-core。仅本次检查在私有目录使用临时依赖，无需将它加入应用。

## UI-15

2026-12-18，工作台重设计。使用项目的 PostgreSQL 19 测试库和临时签名密钥启动 Playwright 服务。前端执行 `bun install --frozen-lockfile`、`bun run prettier --check src e2e`、`bun run build`、`bun run test`、`bun run test:e2e`。构建及格式通过，Vitest 7/7，Chrome 16/16。主 JS 为 586.42 kB，压缩后 184.78 kB，Vite 仍有 500 kB 体积提示。

- 单测增加同一连接的多种证据关系保留。浏览器验证配置预览不产生 POST、搜索并重新打开历史授权、检查器导航，以及 1280、1024、768、390、320 像素宽的表单和预览无横向溢出。
- 从仅查询切换到会议的新增反例曾复现预览错误沿用采购权限的情况。修复后按当前领域和候选意图绘制，会议网关可见。预览不参与实际裁决。
- Taste 浏览器检查覆盖 1440、1024、768、390、320 像素宽的开发与生产预览。开发模式资源量提示在生产预览未复现。人工复看任务类型副标题与图标，未观察到遮挡。Diagram Design 自检覆盖上游架构图样例，动态画布由 Chrome 交互和截图检查覆盖。未验证真机、屏幕阅读器及极端大图的全部走线。

## Phase 4

2026-12-18。基线为本地 dev 与 origin/dev 的 761bfe6。macOS arm64、OpenJDK 25.0.2、Spring Boot 4.2.0、PostgreSQL 19.0、Bun 1.4.5、本机 Chrome。启动脚本检查项目开发库连接，应用回归和迁移仅用 agent_trust_test。初次构建将 classes、test-classes、生成源码与 Maven 状态移到 target 下独立备份，保留 legacy-5fa9218.jar。没有覆盖开发密钥。

```sh
./scripts/local-db.sh start
./scripts/init-keys.sh
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
python3 scripts/restart-test.py
(cd frontend && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run test && bun run test:e2e)
(cd backend && ./mvnw -Dtest=ReconstructionScaleTest test)
# Optional local compatibility run
AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 scripts/restart-test.py
```

|实测|结果|
|---|---|
|Maven|144 通过，0 失败、错误、跳过。含 Spotless、SchedulingIntegrationTest 43 项、EvidenceIntegrationTest 30 项、TraceIntegrationTest 24 项|
|付款与撤销|32 个独立 PostgreSQL PID 逐笔检查申请、ALLOW 与同一回执，首次一次、重放 31 次，实付模拟行 1。另以 8 个 PID 验证两个加锁顺序|
|工作台|冻结安装无变更，Prettier、tsc、Vite 通过。Vitest 6/6，Playwright Chrome 13/13。主 JS 580.84 kB，有体积提示|
|重启|默认四 JVM 通过，普通两家采购 27 事件 42 边。仅公钥、关闭 Flyway、只读连接的最后进程对照付款、换版、预订、遗漏和两类失败，写入口 403|
|旧版|旧 JAR 另开一个 JVM，项目私有套接字 psql 在测试库新建随机 schema，旧程序运行 V1、V2，新版迁至 V6，31 条历史事件图相同，续执行 409，公钥复验相同，清理临时 schema。非默认端口需导出 AGENT_TRUST_DB_PORT|

### 实验 A～J

在 backend 用 `./mvnw -Dtest=SchedulingIntegrationTest#signedSubstitutionIsLocated test` 复现单项。下表 T、E、S 分别指 [TraceIntegrationTest](../../backend/src/test/java/com/agenttrust/trace/TraceIntegrationTest.java)、[EvidenceIntegrationTest](../../backend/src/test/java/com/agenttrust/trace/EvidenceIntegrationTest.java)、[SchedulingIntegrationTest](../../backend/src/test/java/com/agenttrust/scheduling/SchedulingIntegrationTest.java)。部分实验延续已有测试并加强断言。

|实验|复现入口|观察与修复结果|
|---|---|---|
|A 同参数不同决策|T.sameCommandDifferentCausalEvidence|两次下单输出完全相同，48600 分。标准 ALLOW，B 降至 45900 仍选 A 则 DENY，首偏指向 ComparisonAgent 的 DECISION|
|B 签名合法却遗漏|T.validSignedSideBranchIsNotACompleteComparison、S.omittedAttendeeIsAFindingEvenThoughEverySignatureIsValid|已取得的 B 或 cai 留在旁支。签名有效，必要输入缺失，定位决策并拒绝。未取得 B 时只报 QUOTE:B|
|C 数据分支替换|S.signedSubstitutionIsLocated 的 BRANCH、OTHER_DECISION、CALENDAR_SOURCE|原 BRANCH 可放行。现在替换成不同分支或同值异决策都定位 RETURN。日程父节点与 DATA 不同时也能定位|
|D 声明不一致|同上 TOOL、ATTENDEE、LOOKUPS、BOOKING、SOURCE_ID、EXTRA、DUPLICATE。S.signedDoubleAcceptanceBreaksStructureOnly|受理声明与查询、输入或来源不符时拒绝，重复委托受理单独表现为结构失败。重复商户见 E.repeatedMerchantAcrossSignedBranchesCannotCountTwice|
|E 逐跳|E.toolsCanRecoverWithoutInvalidatingAPrefix、E.signedQuoteWithoutShippingCannotProveAnAmount、S.tracesBothBusyListsAndDuration|原排期路径止于 RETURN，现可达每个 INGEST。采购六字段逐跳检查，选中值从 COPY 细分为 SELECT。缺运费原返回 422，现为 UNVERIFIED 并拒绝|
|F 失败|S.signedFailureSurvivesCommit、strictBusyLists、EvidenceCollectionIntegrationTest.technicalFailuresBecomeSignedFacts|原无解抛异常回滚，工具失败追溯 404。现超时、异常、空返回、错配、格式错误和无解在提交后复验，无预订申请、裁决或台账。另测中断回滚|
|G 执行偏离|S.shiftedBookingIsNotCommitted、databaseRejectsNewFractionalBookings、foreignOrderCannotHideBehindVerifiedBooking、aBrokenExecutionLinkCannotConfirmBooking|事务内临时移除 V6 约束模拟历史行并回滚。原偏移 1 微秒和 1 秒被掩盖，现连同 1 分钟偏移均为 UNKNOWN，历史 ALLOW 和原裁决仍可验。异域订单、裁决行异常、摘要或资源错误、缺行及坏结果签名也无法证明执行|
|H 密码学对照|T.verifiesSignedPrefixAndSideBranchEvenAfterQuoteTampering、removedDependencyInvalidatesPayment、S.domainIdIsBoundIntoEverySignature、CryptographyTest|分别更改内容、边、领域、公钥、签名。摘要与签名状态独立，密码学异常不作业务归责|
|I 历史隔离|EvidenceHistoryIntegrationTest.suffixDamageIsVisibleButDoesNotRewriteHistory、historicalReviewLoadsAndVerifiesEachRecordOnce|后续有效付款不改变下单报告。后缀损坏时独立重验前缀，后续执行 UNKNOWN，正常路径不重复验签|
|J 跨进程|[restart-test.py](../../scripts/restart-test.py)|比对完整报告、图、授权替换前后及失败原因。只读模式不能签发或执行。没有引入第二套重建引擎|

### 同机规模对照

两次均独立执行 ReconstructionScaleTest，6/6 通过。每档预热一次，三次有效样本，各列独立中位数，单位 ms。计时从两次批量读取到报告构造，不含采集、HTTP、锁等待、当前授权和台账核对。测试事务回滚。1000 节点是旁支增长，不能外推深链、生产吞吐或尾延迟。

|节点|边|基线总计|本轮总计|加载|建图|摘要|验签|反向 BFS|规则|血缘|
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
|10|12|10.347|8.768|2.018|0.112|0.254|5.497|0.012|0.145|0.168|
|50|76|25.443|26.668|2.427|0.295|0.610|22.313|0.026|0.358|0.147|
|100|151|43.922|42.728|1.523|0.393|0.572|39.183|0.021|0.315|0.106|
|500|751|205.380|200.830|2.692|1.309|2.050|193.856|0.027|0.688|0.141|
|1000|1501|387.207|401.979|4.135|2.353|3.898|389.952|0.022|0.995|0.131|

1000 节点基线三次总计 406.903、387.207、385.820，本轮 394.688、401.979、427.836。基线加载、建图、摘要、验签、遍历、规则、血缘分别 4.113、2.057、3.653、376.150、0.024、1.031、0.137。总中位数增加 14.772 ms，约 3.8%，验签仍占主要时间。样本范围相交，不能把变化归因到某一处修改。

### 过程问题和范围

- 首批 9 个签名反例中 6 项误放行，另 2 项定位错误。增加断言时曾把付款变量写入另一测试，编译失败后修正。一次组合测试 32 连接未在屏障时限内到齐，单独及后续完整回归通过，保留原连接数和超时，未确认偶发原因。
- 前端单测复现 DECISION 边丢失。浏览器用真实后端创建预订，仅在展示层反例拦截重建响应并改为 UNKNOWN，原界面两处误报已预订。实际台账篡改由真库测试覆盖。新失败旅程修正等待条件，首轮全量 12/13 因提示文字不一致失败，统一文案后 13/13。
- 旧 JAR 直接写已升级的表曾因缺 domain_id 返回 500，改为隔离迁移。V4 超范围数据尚未演练。Flyway 对 PostgreSQL 19 提示已验证上限 18。没有运行远端 CI、开发库迁移、真实服务、崩溃恢复或独立锚定实验。

## 阶段 2 复现

2026-12-17，macOS arm64，Java 25.0.2、Spring Boot 4.2.0、PostgreSQL 19.0、Bun 1.4.5、本地 Chrome。脚本启动项目实例并检查开发库连接。所有业务测试、迁移及篡改只用 agent_trust_test，临时测试密钥与开发密钥独立。部分提交型测试会在测试库保留随机主体记录。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw verify)
python3 scripts/restart-test.py
(cd frontend && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run test && bun run test:e2e)
```

|检查|重构前 5fa9218|本轮实测|
|---|---|---|
|Maven|80 通过|92 通过，0 失败、0 错误、0 跳过|
|重启|3 个 JVM|新版本 4 个 JVM，另以原始基线 JAR 写入旧版任务|
|格式、类型、构建|构建通过|冻结安装无变化，Prettier、tsc、Vite 通过，主 JS 574.29 kB|
|Vitest|3 通过|5 通过，含后续事件隔离、预算无虚构 DATA|
|Playwright|10 通过|10 通过，保留触屏、键盘、撤销、审批、查询、错选与遗漏，改测七跳和外部来源|

### 数据库、权限与重建

- [EvidenceIntegrationTest](../../backend/src/test/java/com/agenttrust/trace/EvidenceIntegrationTest.java) 28 项。真实 Future 超时、异常、错配在事务提交后回读，失败证据可验且没有订单。编排线程中断回滚后只剩已提交 ROOT。四个并发任务隔离。旧协议可验不可续签。同价选择跟随 B 的 ID，无 DATA 报 UNVERIFIED。后缀签名、历史、来源、错误边及不可解码输入不改写先前报告。未配对订单、付款摘要错误、订单裁决错误均不能认作已核实成功。
- [TraceIntegrationTest](../../backend/src/test/java/com/agenttrust/trace/TraceIntegrationTest.java) 24 项。对比完全相同的候选、不同最低价判断，QUOTE:B 与 DECISION_INPUT:B 分开。检查删除依赖、替换签名、跨任务、回滚与幂等。32 个 PostgreSQL PID 一次执行、31 次重放，另以 8 个 PID 分别控制付款先锁和撤销先锁，逐一检查返回与台账。
- AuthorizationIntegrationTest 18 项，含过期、仅查询、v1/v2、跨版本、并发确认和确认后降价。过期使用隔离事务调整时间，没有实际等待一小时。BackendIntegrationTest 12 项，覆盖 Flyway、HTTP 与数据库约束。CryptographyTest 2 项，ObservabilityIsolationTest 2 项，含错键、错域、零采样、失败导出器及上下文异常。
- ReconstructionScaleTest 6 项，含深度 64/65 与 1025 节点、4097 边哨兵。historicalReviewLoadsAndVerifiesEachRecordOnce 用真实 Repository 和密钥对象计数，已付款任务回查较早的订单申请，事件与边各读一次，全任务每事件验签一次，零签发。该计数未覆盖驱动内部语句或锁等待。实际计划见[数据库设计](../database/DATABASE_DESIGN.md)。

### 跨 JVM 兼容

脚本依次开启遥测、关闭、零采样、只读公钥。普通两家任务 27 事件、42 条边。校验报告、图、原始裁决和回执，跨主体 404，三进程换版后重复审批 409。第四个进程没有私钥，关闭 Flyway，连接只读，完整报告相同，执行返回 403。

另用本轮重构前构建的旧 JAR 在测试库创建 schema 1 重试任务。复现时在 backend/target 放入可信的 5fa9218 构建，命名 legacy-5fa9218.jar。根目录执行 `AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 scripts/restart-test.py`。实测 31 条旧事件保持原样，新版报告 COMPLETE，旧任务执行 409，无历史改写。默认 CI 不依赖旧 JAR，常规 Maven 测试含独立 schema 1 签名记录。历史实验代码与旧测试记录见 [5fa9218](https://github.com/disi11usion/agent-trust/tree/5fa92183fa9e62e95370e718bc13e04eaf2accbd)。

## 性能实测

同一 JVM 每档预热 1 次，重新创建不同任务测 3 次，共 15 个有效样本。各档在测试事务内执行，最后回滚。表中是各列独立中位数，单位毫秒，不能把各列直接相加。查询和图处理总耗时从两条批量读取开始到核心 TraceReport 构造完成，不含任务创建、HTTP、主体、锁等待与台账。采集列含任务、授权、签名和真实写入，不含提交。摘要列包括 DAG 和滚动摘要，验签列含检查点构造，血缘列含路径索引。

|节点|边|采集|加载|建图与结构|摘要|验签|反向 BFS|采购检查|血缘|总重建|
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
|10|12|8.492|0.715|0.028|0.063|4.085|0.010|0.079|0.028|5.047|
|50|76|36.905|0.711|0.062|0.213|19.961|0.017|0.178|0.041|21.252|
|100|151|73.021|0.688|0.113|0.408|40.111|0.017|0.197|0.040|41.585|
|500|751|340.349|2.160|0.378|1.754|205.159|0.021|0.385|0.052|210.274|
|1000|1501|638.265|3.822|0.718|3.326|395.220|0.019|0.551|0.064|404.131|

10 个节点故意缺少输入。其余为完整两家采购叠加并列的多跳模拟元数据调用，每跳包含 DELEGATE、ACCEPT、INGEST、RETURN 和 DATA，最多连续四跳，末尾可能有一对受理事件。大图主要增加旁支，真实采购祖先数量没有同比增长，不能据此估计千节点深链、生产吞吐或尾延迟。

最终 1000 节点总重建分别为 403.499、410.557、404.131 ms。较早开发轮为 378.768、381.667、379.169 ms。样本有限，不作性能提升或回退结论。成本集中在每事件验签。重跑可在 backend 执行 `./mvnw -Dtest=ReconstructionScaleTest test`，检查 TRACE_SCALE。未报告 p95 或 p99。

## 过程问题与限制

- 基线 Chrome 提示 ResizeObserver。首轮新界面 9/10，原断言混入后续裁决，已改为 24 个前缀节点并单独断言拦截。最终 10/10。
- 首轮 Maven 成功，外层 zsh 汇总误用只读变量后复跑。后续计数断言曾误测 Spring 代理，改为测实际对象。中断回归复现提前恢复中断位会关闭 JDBC 套接字，改为传播带原因为 InterruptedException 的 CancellationException，回滚后由 MVC 返回 503。重试输入回溯也已改为穿过原始 FAILURE 找到 ACCEPT。
- Flyway 提示已验证上限 18。Vite 提示主包超过 500 kB。未在开发库应用 V3，未对真实外部工具、断电恢复、独立签名身份或外部锚点验收。CI 配置已更新，远端结果单独查看。

## 阶段 3 · 领域中立网关与第二个领域（2026-12-17）

本轮在云端容器执行，环境与以上记录不同：OpenJDK 25.0.5、**PostgreSQL 16**（容器内没有 19，CI 仍用 19）、Bun 安装时把锁文件中的镜像地址临时替换为 registry.npmjs.org，锁文件未改动。

|命令|结果|
|---|---|
|`./mvnw verify`（改动前基线）|92 项通过|
|`./mvnw verify`（改动后）|104 项通过：新增 SchedulingIntegrationTest 6 项、BackendIntegrationTest 的 JSON limits 约束 6 项|
|`python3 scripts/restart-test.py`|四个 JVM 通过，含仅公钥只读重建|
|`bun run build`、`bun run test`、`bun run test:e2e`|构建通过，Vitest 5/5，Chrome 10/10|
|迁移兼容（一次性脚本，未入库）|见下|

迁移兼容的做法：先用改动前的 dev 版 JAR 在空库 `agent_trust_migration` 上跑 V1～V3，经 HTTP 写入已付款（RETRY_A）、被拒绝（WRONG_CHOICE）、等待确认后补充授权、待付款四类任务，记录六个目标请求的 trace-report；停掉后用新 JAR 启动同一库（自动执行 V4、V5），再取同样六份报告。除字段改名 `paymentPreview` → `requestPreview` 外全部相等，包括 COMPLETE 状态、签名可信、记录裁决 VERIFIED 和执行阶段。迁移前留下的两笔待付款在迁移后执行均为 ALLOW 并得到回执。

SchedulingIntegrationTest 覆盖：标准预订 ALLOW 且台账配对为 COMMITTED；省略一位参会人的日程得到 OMITTED_ATTENDEE 与 SLOT_CONFLICT，签名全部有效但拒绝；晚于最早空闲时段得到 NOT_EARLIEST；同一份证据用另一领域标识验签失败、改任务领域被外键拒绝；排期授权不能带 PAY；不支持的原文和跨领域确认被拒绝。

未覆盖：会议排期没有前端和 HTTP 接口、没有并发与重启测试；没有在 PostgreSQL 19 上实测 V4、V5（CI 会跑）。

### 会议排期接入 HTTP 与工作台

同一容器环境（PostgreSQL 16）。合入阶段 3 后 dev 上的 CI（PostgreSQL 19）已通过。

|命令|结果|
|---|---|
|`./mvnw verify`|105 项通过（新增按领域路由提交的 HTTP 测试）|
|`python3 scripts/restart-test.py`|通过；新增经 HTTP 创建并预订会议，第四个仅公钥只读 JVM 重建结果一致|
|`bun run build`、`bun run test`、`bun run test:e2e`|构建通过，Vitest 5/5，Chrome 11/11（新增排期旅程：遗漏参会人被拒绝并能跳到遗漏日程，正常排期预订成功并能查看 start 的来源）|

## RECOVERY-21

2026-12-18，PostgreSQL 19.0，测试库 V7 → V8。根目录启动数据库后，在 backend 运行 `./mvnw -Dtest=TraceIntegrityIntegrationTest,TraceIntegrationTest,ConfirmationRecoveryTest,ConcurrentConfirmationTest,PaymentConcurrencyIntegrationTest,CrashRecoveryTest verify`，再从根目录执行 `python3 scripts/restart-test.py`。

- 专项 34 项和独立进程崩溃 8 项通过。确认提交前退出，公钥读者仅见 ROOT、六条未完成尝试，无订单。提交后退出，读者核实已有订单和付款申请。五处确认中断重试各为一订单、零付款，其中提交后重试 replay=true。付款三个退出点最终均只有一笔。四进程脚本在新进程用原请求恢复已付款任务，确认响应除 replay 外不变，图不变。
- 八个独立 PostgreSQL 连接同时重发回滚后的确认，七个重放，一个首次成功，相同订单申请和后续申请，仅一次裁决，无付款。原三十二连接付款和八连接撤销竞争继续通过。
- 首轮全量测试有一条旧断言要求同参数重复确认报错。更新为错误版本、场景冲突和正确重放三项。复跑遇到缓存测试字节码含 Unresolved compilation problems，单独移开该产物让 Maven 重新编译后通过。未执行数据库宕机或外部工具恢复。

## PERF-22

2026-12-18，JDK 25.0.2，macOS arm64，本机 PostgreSQL 19.0。运行 `(cd backend && ./mvnw -Dtest=HistoryCostTest,LockCostTest test >target/perf22.log 2>&1) && python3 scripts/perf-summary.py backend/target/perf22.log`。首轮四组规划样本遗漏 sources 被业务检查挡住，按授权填入 sources 后重跑，10 项通过。每格预热一次再测五次，以下单位为毫秒，各列独立取中位数。

|目标前缀节点|附加规划嵌套层数|完整历史节点|采集|两次 SQL|建图|摘要|验签|前缀与报告|重建总计|
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
|20|0|20|28.983|1.372|0.111|0.302|8.989|0.510|11.611|
|80|1|80|73.374|1.190|0.254|0.421|31.337|0.519|33.469|
|80|5|80|69.334|0.760|0.240|0.369|30.162|0.380|31.889|
|80|20|80|67.315|0.730|0.221|0.368|29.985|0.321|31.647|
|320|5|320|254.165|1.699|0.753|1.176|121.028|0.618|125.234|
|20|0|80|65.781|0.554|0.219|0.317|30.241|0.330|31.607|
|20|0|320|257.724|1.428|0.700|1.121|120.900|0.352|124.798|

每层三个事件，最深旁支含 ROOT 与授权共 62 层。后缀按五层分组。前缀目标始终为两商户标准申请，金额 48600，断言结构可信且业务完整。采集从提交到写完合成历史，含本地模拟、签名与 SQL，整组在测试事务内回滚，开始记录与新 ROOT 同事务，未计独立提交、V8 受理和网关。SQL 包含 JDBC、映射和传输。总计从读取至前缀报告，不含台账对账。预热、轮次和样本量均不足以推断深度越大越快。

锁实验使用三商户待付款任务，独立后端 PID 屏障起跑。FOR UPDATE 往返包含等待、调度和 JDBC，单连接提供无竞争参照。每个返回均核对相同摘要和 PROPOSED，最终一订单、零付款。P95 用最近秩法。

|连接|样本数|取锁中位数|取锁 P95|锁内重建及对账中位数|
|---:|---:|---:|---:|---:|
|1|5|0.107|0.160|13.356|
|8|40|44.785|89.901|12.547|
|16|80|94.651|188.307|12.467|

在项目测试库执行 [dag-plan.sql](../database/dag-plan.sql) 的 EXPLAIN ANALYZE。目标按 execution_events_pkey 查找用 0.031 ms。29 个事件按任务组合索引 Bitmap Index Scan，授权版本索引嵌套连接并按序排序，0.051 ms。46 条边以依赖表主键 Index Only Scan 合并连接事件，0.051 ms。任务前导列限制读取范围，沿用原索引。计划为单次服务端样本，未与 JDBC 样本直接相减。

## TRUST-23

2026-12-18，`(cd backend && ./mvnw -Dtest=HistoryAnchorTest,EvidenceHistoryIntegrationTest,TraceIntegrityIntegrationTest verify)` 17 项通过。覆盖合法延长、截尾仍验签为真、同位置异摘要、无效清单和跨主体读取。

项目根运行 `python3 scripts/trust-test.py`。测试仅在 agent_trust_test 使用随机隔离 schema。旧钥签 25 个事件，pg_dump 导出该 schema 全表。新钥签付款结果，27 个事件跨两把钥匙。只给新公钥时拒绝启动，补入旧公钥后只读进程核实原回执、六个调用和检查点。pg_restore 恢复付款前的整个隔离 schema 后，无锚点读者仍能验签，付款回到 PROPOSED。保留库外第 27 项锚点后启动报 ANCHOR_TRUNCATED，用快照后新建任务的锚点启动报 ANCHOR_TASK_MISSING。脚本清理临时 schema 和密钥。只模拟应用数据整体逻辑回退，未回滚 PostgreSQL 集群或验证独立设备。

## AI-24 与本轮总验收

2026-12-18，基线 dev 5fb60c6。数据库启动脚本在沙箱内启动失败，按权限流程在沙箱外重跑成功。启动脚本自检开发库，业务测试只连接 agent_trust_test，未迁移开发库。检查本地 Spring AI 接口时两次 javap 未返回，已结束这两个进程。随后通过本地依赖编译和直接调用 Spring AI 2.1.0 的 Mock 实现验证。

- ReviewAdvisorTest 9 项和 AnalysisIsolationTest 3 项通过。覆盖无效 JSON、伪造权限、重复键、越界枚举、超时、失败不重试、事务守卫、主体隔离和损坏后缀。OMIT_B 分析后仍为 DENY，报告相同，零订单、零付款。重启脚本另验只读进程拒绝写分析。真实供应商调用次数为零。
- Maven 195 项，失败、错误、跳过均为零，Spotless 通过。V9 测试库四进程重建 27 个事件、42 条边，旧版隔离迁移 31 个事件不变。最终 JAR 换钥和回滚实验复跑通过。Flyway 仍提示验证版本上限为 PostgreSQL 18。
- Bun 冻结安装无变更，构建通过，Vitest 8 项和 Chrome 20 项通过。Vite 提示主包 589.97 kB 超过 500 kB。未修改前端源码，未调用外部业务。

从仓库根目录复现，旧版演练依赖本地已有的历史 JAR。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
python3 scripts/restart-test.py
AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 scripts/restart-test.py
python3 scripts/trust-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
git diff --check
```

## VERIFY-25

2026-12-18，本机 JDK 25、PostgreSQL 19.0，agent_trust_test。根目录先执行 `./scripts/local-db.sh start`，然后运行以下命令。

```sh
(cd backend && ./mvnw spotless:apply -Dtest=TraceIntegrationTest,IncrementalVerificationTest,IncrementalCostTest,EvidenceHistoryIntegrationTest,HistoryAnchorTest,PaymentConcurrencyIntegrationTest verify >target/verify25.log 2>&1)
python3 scripts/verification-summary.py backend/target/verify25.log
python3 scripts/restart-test.py
```

专项 32 项通过，零跳过，四 JVM 与仅公钥复验通过。实际验签次数由独立 spy 核对，同一任务再次核验为零次，付款追加两事件后只验两次。错误领域、旧签名、keyId、正文、历史摘要、决策边和后缀篡改均被识别。六组数据库破坏测试逐一对比完整 Integrity，网关拒绝且零付款。首次失败不填缓存。原同参异因、签名合法漏报价、32 连接付款和撤销竞争继续通过。

每个规模在同一测试事务内生成签名申请与三个后续规划事件。按边界从 PostgreSQL 分别重读原图和延长图，交替两模式顺序，每轮先新建验签器冷读。一次预热后五轮，表内是毫秒中位数。核验含哈希与验签，总计从两次批量 SQL 到前缀 TraceReport，逐份断言报告相等，不含采集、锁、台账核对或 HTTP。倍数为两列总计之比。

|原节点|追加|原图冷读总计|全量核验|增量核验|全量总计|增量总计|倍数|
|---:|---:|---:|---:|---:|---:|---:|---:|
|20|0|8.132|7.509|0.186|8.291|0.826|10.04|
|20|3|8.132|8.555|1.414|9.304|2.227|4.18|
|80|0|30.714|29.676|0.624|30.788|1.936|15.90|
|80|3|30.714|30.173|1.629|31.172|2.874|10.85|
|320|0|120.122|119.792|1.881|121.835|4.249|28.67|
|320|3|120.122|120.365|2.888|122.483|5.010|24.45|

该表测量进程内热前缀，不推算生产吞吐量。PERF-22 是此前全量版本的历史记录，复跑旧实验用 `-Dagenttrust.verification=FULL`。

### 同任务锁竞争对照

用 `(cd backend && ./mvnw verify >target/phase6-recheck.log 2>&1)` 取得默认增量样本。再运行 `(cd backend && ./mvnw -Dagenttrust.verification=FULL -Dtest=HistoryCostTest,LockCostTest,TraceIntegrationTest,TraceIntegrityIntegrationTest,PaymentConcurrencyIntegrationTest test >target/phase6-full.log 2>&1)`，全量模式 34 项通过。分别对两个日志运行 `python3 scripts/perf-summary.py`。两个独立 JVM 按 PERF-22 的同一方法测量，不启用动态锚点。单位毫秒，每组预热一次后取五轮，取锁含 SQL 往返时间。

|连接|全量取锁中位数|增量取锁中位数|全量取锁 P95|增量取锁 P95|全量锁内重建中位数|增量锁内重建中位数|
|---:|---:|---:|---:|---:|---:|---:|
|1|0.082|0.079|0.108|0.099|12.218|1.302|
|8|45.055|5.582|90.986|11.110|12.700|1.411|
|16|98.817|11.411|191.608|24.610|12.690|1.535|

所有样本核对相同报告摘要与待执行状态，每组仅一订单、零付款。同任务串行重建受益于重复验签减少。单连接取锁本身差异很小，不能据此推断不同任务同时执行时的吞吐。

## TRUST-26

2026-12-18，JDK 25.0.2，PostgreSQL 19.0。根目录执行以下命令。脚本自建临时密钥、保护目录和测试库内的随机 schema，结束后清理。旧版演练另需本机已有历史 JAR。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
python3 scripts/anchor-test.py
python3 scripts/restart-test.py
python3 scripts/trust-test.py
AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 scripts/restart-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e)
git diff --check
```

- AnchorJournalTest、HistoryAnchorTest、IncrementalVerificationTest 专项 14 项通过。覆盖重复发布、清单移除、降序、同序不同值、受保护代缺失和摘要损坏、未初始化、旧清单、失败后重试、热前缀重新检查下界。中断实验由测试恢复到已写新代、工作清单仍旧的文件状态，没有模拟文件系统断电。
- 双发布 JVM 竞争只有一次 changed=true。原始 ROOT 由公钥读者登记，首次推进到 25 项。模拟改名中断后重新核实并修复，无新代。再以 1000 ms 间隔启动独立公钥进程，观察付款后的 27 项和显式开启的第二个任务登记。重复付款返回原回执。恢复付款前整个测试 schema 后，发布器拒绝推进，工作清单及三代更新记录保持原样。
- 将先前 25 项快照预热后，再把独立目录的第 2、3 代同步到测试副本。HTTP 读者仍能核实原签名，历史核验显示 ANCHOR_TRUNCATED。重试付款返回 409，完整图及裁决不变，实际未付款。
- 第一次全量回归在测试期间出现编译输出重写。ORDER_AFTER_COMMIT 的重试进程报 PaymentRow 类缺失，DatabaseConstraintsTest 和 BackendIntegrationTest 遇到缺少测试类的上下文错误，共 1 项失败、19 项错误。该轮不计为通过。
- 重新运行 Maven verify 通过 211 项，失败、错误、跳过均为 0，含崩溃 8 项、数据库约束 14 项、后端基础集成 5 项。Spotless 通过。Bun 冻结安装无变化，构建、Vitest 8 项、Chrome 20 项通过。Vite 仍提示 589.97 kB 主包，Flyway 仍提示 PostgreSQL 19 高于其已验证版本 18。业务测试仅连接 agent_trust_test，无新迁移。
- 最终 JAR 的四进程重启复验通过，标准付款 27 事件、42 条边。隔离 schema 旧版迁移保留 31 个事件。轮换脚本验证仅新公钥时拒绝、加入旧公钥后通过，并分别复验 ANCHOR_TRUNCATED 与 ANCHOR_TASK_MISSING。未启用真实模型。

## Phase 8

2026-12-22，本地 dev 基线 912337a。JDK 25.0.2、Spring Boot 4.2.0、Wrapper Maven 3.9.11、PostgreSQL 19.0、Bun 1.4.5、Chrome。单独工作区和集群，端口 56438。脚本初始化时按项目约定检查开发库连接。所有测试、旧版迁移、性能实验仅操作 agent_trust_test。复现时端口须与本工作区 .env 一致，默认集群使用 55432。

```sh
export AGENT_TRUST_DB_PORT=56438
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
python3 scripts/restart-test.py
python3 scripts/trust-test.py
python3 scripts/anchor-test.py
(cd frontend && bun install && bun run build && bun run test && bun run prettier --check src e2e && bun run test:e2e)
```

### 结果与反例

- 修改前 verify 214 项通过。旧实现先复现查询授权下 PAY 抛异常，确认回滚只剩 ROOT，calls 为空，测试因缺少拒绝表失败。最终 verify 235 项，失败、错误、跳过均为零。Spotless 通过。V10 → V11 和全新 schema 均成功，Flyway 对 PostgreSQL 19 给出仅验证到 18 的警告。
- 真实库新增 RejectionIntegrationTest 6 项、RiskIntegrationTest 9 项、ToolCoverageIntegrationTest 5 项。两个外层连接处理八个独立任务并发拒绝，每任务一行。32 个不同 PostgreSQL PID 在屏障后并发付款，所有回执相同，仅一次非重放、一张订单、一笔付款、三次查询返回和零拒绝。覆盖原崩溃恢复、撤销竞争和事务回滚。ToolArchitectureTest 1 项为编译产物检查，无数据库。
- 四进程脚本比较重启前后的完整报告、公钥验证拒绝、持有者隔离、只读连接、分析拒绝和付款幂等。另用前述 AGENT_TRUST_LEGACY_JAR 指向本机已有 5fa9218 构建，临时 schema 的 31 条 schema 1 事件保持一致。换钥、旧公钥、锚点回退、双发布者竞争和热读者 409 均通过。没有启动线上环境。
- 前端构建、Prettier、Vitest 8 项、Playwright 26 项通过。浏览器新增 6 项，覆盖双主题、390 像素手机视口、键盘、历史刷新、旁支和路径高亮。Vite 主包超过 500 kB，未调整分包。实际手机、远端 CI、独立工具服务和公开部署未验收。
- 迭代中修复 Java 枚举歧义和返回遗漏、重试后输入顺序、错误日历签名夹具与调度资格冲突、架构检查未识别合成类。首次 Chrome 25/26，新场景改动了方向键次序，移至原选项后全部通过。环境无 bunx，使用已安装的 bun run prettier。

### 性能和 SQL

同机同库，基线和最终 JAR 各启新 JVM 和临时 schema，关闭遥测。连续发 16 次三家 500 元 STANDARD，前 5 次预热，后 11 次取本机 HTTP 中位数。每次创建新任务，单独计时 confirm、紧随其后的付款 trace-report，然后检查历史 ALLOW，不执行付款。规模测试和验签实验运行 verify 后用 scripts/perf-summary.py、scripts/verification-summary.py 处理各自日志，每组 5 个样本。

|项目|基线|本批|
|---|---:|---:|
|确认，毫秒|43.625|45.072|
|付款报告，毫秒|7.224|7.265|
|三家主事件 / 独立开始|29 / 7|29 / 7|
|PERF22 320 节点 5 跳重建，毫秒|128.025|128.501|
|VERIFY25 320 节点追加 3 项 FULL，毫秒|131.144|125.200|
|同样前缀增量，毫秒|5.500|4.997|

同价付款前缀在一次测试中循环 1000 次调用 resolve，均值 3875 纳秒，不含加载与验签。小样本受 JIT 和调度影响，确认耗时包含主链、网关和 SQL，不能把差值全部归于工具边界。工具每次多规范摘要、参数核对和一次性集合操作，未单独隔离计时。没有新增每节点 SQL，未采集数据库全局语句统计。

按代码计，拒绝增加一次独立签名和一条 INSERT。风险解析和工具参数绑定增加零条 SQL。拒绝接口无记录时查归属和拒绝两次，有记录另批读事件和边。calls 为归属、开始、事件、边四次读取，原先空记录提前返回，现在多两次读取以发现开始记录被全部删除。首次确认的恢复检查也承担该成本。工作台按需展开工具记录。以上不含事务控制、锚点文件读取和连接初始化。

真实库执行以下计划，子查询只用于选取样本，业务代码绑定任务 ID。

```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM rejected_attempts
WHERE task_id=(SELECT task_id FROM rejected_attempts LIMIT 1)
ORDER BY occurred_at,attempt_id;
```

观察到 Index Scan using rejected_attempts_pkey，Index Searches 1，返回 1 行，quicksort 25 kB。含样本选取的执行时间 0.102 ms。当前没有为每任务少量拒绝另加排序索引，不据此推断大任务吞吐。

## 已提交结果重放

2026-12-22，测试库切换规则后先复现 5 个 409。修复后在 backend 执行 `./mvnw test -Dtest=RuleReplayTest,ConfirmationRecoveryTest,FrozenEvidenceTest,PaymentConcurrencyIntegrationTest`，24 项通过。一次编译中间产物丢失，串行重跑恢复。旧样本按事件序号排列后可满足自引用外键，无需禁用约束。样本取自改动前本地 JAR，在隔离 schema 采集，保存 263 个事件、授权、台账、预期结果和公钥，未保存 Cookie、私钥。

## POLICY-39 · 规则版本与裁决明细

2026-12-22，在 backend 运行 `./mvnw test -Dtest=PolicyUpgradeTest,PolicyIntegrityTest,RuleReplayTest,FrozenEvidenceTest,ConfirmationRecoveryTest,ApprovalIntegrationTest,LegacyEvidenceIntegrationTest,EvidenceExecutionIntegrationTest`，43 项通过，含跨 JVM 改规则及旧版公钥样本。

## RECON-40 · 外部输入正向溯源

2026-12-22，`./mvnw package -Dtest=ForwardTraceTest,RiskIntegrationTest,PolicyIntegrityTest` 31 项通过。采购枚举全部场景、排期普通日历与合成显式依赖、换版、跨任务及后缀损坏均有覆盖。Bun 构建与 Vitest 8 项通过。Chrome 证据专项首次桌面跳转焦点丢失，改为报告挂载后聚焦，`bun run test:e2e e2e/evidence.spec.ts` 9 项通过，检查 1440 浅色和 390 石墨布局。

## 本地慢速搜索与并发撤销

2026-12-22，`./mvnw test -Dtest=SlowSearchTest,ConfirmationRecoveryTest,ToolArchitectureTest,ToolCoverageIntegrationTest,EvidenceCollectionIntegrationTest` 25 项通过。工具内额外等待 350 ms，正常确认 405 ms，3 次搜索。真实 2 秒截止后重试成功 2066 ms，忽略中断后迟到 2070 ms，均 4 次搜索、1 次超时、3 份有效报价。均选 A，48600 分，1 单 0 付款。旧尝试返回 123 分，释放前后证据、调用和台账相同。另补充日历并行失败重放，签名结果所指的失败可早于其他并行分支终态。

三条独立 PostgreSQL 连接分别确认、撤销、观测。撤销等待期间普通读取仍见 PENDING_CONFIRMATION、0 单。每 10 ms 采样，最后一次观测锁已等待 402.351 ms，撤销调用 411.840 ms（不计外层提交）。订单先提交，随后撤销成功，状态 RUNNING 且授权失效。再次付款得 REVOKED，状态 DENIED，仍 1 单 0 付款。单机单次数据，不外推吞吐和极值。

## 本轮完整回归

2026-12-22，macOS、JDK 25.0.2、Spring Boot 4.2、PostgreSQL 19.0、Bun 1.4.5。本机启动脚本检查项目库，所有业务测试只连 agent_trust_test。没有新增或修改 Flyway 迁移。以下从仓库根运行。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply verify)
(cd backend && ./mvnw test -Dagenttrust.verification=FULL -Dtest=TraceIntegrationTest,IncrementalVerificationTest,RuleReplayTest,FrozenEvidenceTest,PolicyIntegrityTest,ForwardTraceTest,PaymentConcurrencyIntegrationTest,HistoryAnchorTest,ConfirmationRecoveryTest)
(cd frontend && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run build:demo && bun run test && bun run test:e2e)
python3 scripts/restart-test.py
python3 scripts/trust-test.py
python3 scripts/anchor-test.py
```

- Maven 276 项，失败、错误、跳过均为 0。Spotless 通过。包含同参异因、签名合法但遗漏报价、32 条独立连接付款和 8 个崩溃点。另跑 FULL 模式 68 项通过，与主回归有重叠。第二次慢速实验观测到锁等待至少 378.003 ms，撤销调用 398.583 ms，最终仍为一笔订单、零付款。
- 四 JVM 验证标准付款 27 事件、42 条边。仅公钥进程重建风险与正向列表，其他持有者查询返回 404。历史公钥换钥、并发发布、锚点截断、整任务缺失和热读取回退均通过，回退后网关返回 409，无新增付款或裁决。
- 另在目标目录准备两个可信旧 JAR。5fa9218 用本地 Git 归档的 backend 单独运行 Maven 打包，pre-policy 为本轮修改前的本地 JAR。二者均不入库。以下脚本各自创建并清理独立测试 schema，不能互换两种旧版。

```sh
AGENT_TRUST_LEGACY_JAR=target/legacy-5fa9218.jar python3 scripts/restart-test.py
python3 scripts/policy-test.py backend/target/pre-policy.jar
```

- schema 1 的 31 条旧事件未改变，旧申请 409 RULES_CHANGED。规则版本上线前的 schema 2 任务可重放原回执、首次确认和拒绝原因。三处继续执行被阻止，五份图未变，两次撤销成功。最初试跑误把撤销的空响应当 JSON，改为核对 HTTP 状态、空体及 REVOKE 事件后通过。合成任务的 ROOT 被修改后，新的公钥进程报告 UNVERIFIED、INVALID、UNKNOWN。
- 前端冻结安装、Prettier、标准与 demo 构建通过。Vitest 8 项、Chrome 29 项通过，手机使用浏览器视口模拟。Flyway 提示最高验证至 PostgreSQL 18，Vite 主包约 600 kB，超过 500 kB 提示线。本轮未测多任务慢查询耗尽连接池、外部商户、模型、远端 CI 或部署。

## V23 复查

在原有隔离测试 schema 上先保存任务与签名链头、契约摘要、事件摘要的有序聚合结果，再从 V22 升到 V23。50 个任务、13 份契约、2,005 个事件数量与各组摘要一致。MigrationTest 还覆盖从空 schema 完整应用 23 个迁移以及在 V18 插入两条旧任务和事件后依次应用五个迁移。数据库均为本 worktree 的 PostgreSQL 19.0、端口 55433、agent_trust_test。Flyway 提示已验证到 PostgreSQL 18，实际迁移与 validate 均通过。

代码行数按 Git 跟踪的 java、rs、ts、tsx、css、js、mjs、py、sh、sql 文件统计，包含测试、注释、空行和已归档迁移，排除依赖与生成物。main 38,749 行，清理前 183a1aa 为 43,964 行，清理后 19,343 行。

版本 60 自描述样例与上报字节均来自独立临时进程。测试向量只包含公开验签材料与模拟消息。最后一次从 V22 升至 V23 后复跑日常检查、full、settlement-scenarios.py all 及实际工作台 22 项浏览器验收均通过。未做真实部署和线上验证。
