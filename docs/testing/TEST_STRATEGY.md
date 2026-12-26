# 测试策略

脚本入口见[脚本目录](../../scripts/README.md)。以下结果都来自本机，旧任务的逐次记录见 Git 历史。

## 按改动选择测试

|使用时机|命令|覆盖范围|
|---|---|---|
|日常开发|`./scripts/check.sh`|Java、应用服务端与页面单测、本地启动器，单个隔离栈跑标准采购、调高金额和正常会议|
|提交前或修改签名、授权、存储|`./scripts/check.sh full`|替代日常命令。沿用 CI 各子命令，覆盖登记、退役与轮换、契约版本切换、对账分类、5 个代表场景、独立重建、未知打印、必要转交缺失、篡改、故障拒付和 32 路同票付款|
|19 场景和多轮授权专项|`python3 -B -m scripts.integration.scenarios60`|14 组采购、5 组排期、扩权和只读重建|
|订单和异票结算专项|`python3 -B scripts/settlement-scenarios.py core`|含迟到回执、多次结论及同票异票付款|
|并发、补报与进程恢复|`python3 -B scripts/settlement-scenarios.py stress`|接在 full 后，只跑三轮各 32 用户及六处强退，避免重复场景与基础结算|
|凭证到期与续确认|`python3 -B scripts/settlement-scenarios.py reconfirm`|等待首张凭证自然到期，约一分钟|
|工作台|在真实栈执行下方 Chrome 命令|保留主路径、旁支、结论绑定、来源、字段图、历史授权、偏移、访问控制和过期响应隔离|

`check.sh backend` 仍跑完整后端组，`check.sh all` 兼容 full。旧的 `settlement-scenarios.py all` 仍可单独使用。命令之间共用 backend/target，请勿同时执行。日常与 full 都包含 Maven verify 和应用单测。Rust 专项、页面生产构建、部署检查和并发付款放在 full。包名变更后可先清理 target。

## 依次运行完整验收

```sh
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432
./scripts/local-db.sh start
# 确认返回 agent_trust_test 后继续
(cd backend && ./mvnw spotless:apply && ./mvnw clean verify)
./scripts/check.sh full
python3 -B -m scripts.integration.scenarios60
python3 -B scripts/settlement-scenarios.py core
python3 -B scripts/settlement-scenarios.py stress
python3 -B scripts/settlement-scenarios.py reconfirm
python3 -B -m scripts.integration.unknown_task --browser --measure
python3 -B -m scripts.integration.transfer_integrity --browser
python3 -B scripts/settlement-scenarios.py late-browser
python3 -B -m scripts.integration.isolated_apps --browser
python3 -B -m scripts.integration.choices
python3 -B -m scripts.integration.browser
```

浏览器专项复用 full 构建的页面，各用临时身份和测试 schema。不要停止原有服务。跨版本专项另需保留对应历史版本构建的 JAR，路径见本页末尾。旧包和新包仅在临时 schema 中切换。

已有项目集群时，先在项目根设置 `AGENT_TRUST_TEST_ONLY=1` 和实际的 `AGENT_TRUST_DB_PORT`，再启动测试库。首次初始化见 [README](../../README.md#本地运行)。检查日志时不要复制 Cookie、令牌或私钥。

## EVID-88 至 92 · 验收记录

沿用上方命令。只有重建实验需要额外的统计步骤，完整运行后执行 `python3 -B -m scripts.experiments.evidence --browser --measure`。需要保留同一构建下的 target/reconstruction.csv 和 drift.json。日常检查不启动新增模拟栈。

|本轮执行|本地结果|
|---|---|
|local-db.sh start，基线 clean verify，cargo build --release --locked|agent_trust_test，PostgreSQL 19.0，旧版 84 项通过。单独保留原版及首版规则 JAR|
|spotless:apply，clean verify|86 项，0 失败、错误和跳过。图组合在 1 个测试方法内完成|
|check.sh full|修正后通过。Rust 15 项、Bun 16 项、Vitest 48 项、部署脚本 33 项、本地启动器 7 项，含真实签名演练与 32 路同票付款|
|scenarios60，choices|19 个场景、多轮授权，135 组签名业务组合|
|settlement-scenarios.py core、stress、reconfirm|同票与异票并发、迟到回执、两次各 11 份不匹配回执拒绝、3 轮各 32 用户、强退恢复、确认过期及续签通过|
|unknown_task --browser --measure，transfer_integrity --browser|打印、公钥重建、敏感字段和缺失转交通过。12 个签名定位样本见[实验](../experiments/README.md)|
|late-browser，isolated_apps --browser，integration.browser|晚到回执、两站隔离、JVM 不可用清屏和 27 项 Chrome 验收通过|
|experiments.evidence --browser --measure|独立签名登记、输入边界、竞争名额、两类原件损坏、停机复验和 1440 / 390 像素工作台|
|integration.legacy_replay|分别使用保留的基线与规则升级前 JAR，在临时 schema 生成 47 条签名事件，切换到 V27 后以只读进程比对|

兼容命令为 `python3 -B -m scripts.integration.legacy_replay /绝对路径/旧版.jar`。原件比较独立核对每条事件 ID、哈希、链头、答复和三类原始消息摘要，并比较授权、结论、回执依据、因果图和字段图。只使用可信的本地历史构建。60.1 为本轮中间构建，未作为正式版本发布。

第一次 full 在契约切换后发现普通查询的执行资格时点随时钟变化。无适用申请时改为空，保留逐字段相等断言。初次浏览器专项读到了旧 dist，重新构建后复验。并发验收发现右分支采用左侧数据时曾把两条委派路径合并显示，改为按执行票据分别核对。手写图增加先后顺序检查。Flyway 提示 PostgreSQL 19 超出其已验证的 18，Vite 提示追溯台分块大于 500 kB。V25 保护测试预期拒绝非空旧表并回滚。

## UI-87 · 调用链摘要与字段来源

在项目根按上方步骤确认测试库后执行 `./scripts/check.sh full`，再串行执行 `python3 -B -m scripts.integration.browser`。重点核对以下行为。

- 在 1440 和 390 像素下从收款回执选择金额、商户、收款方和币种。检查摘要自动打开、滚动回顶部、完整依赖链接与清除高亮。排期开始时间有并列来源，计算说明只在存在计算输入时显示。
- 从回执查看签名结论和其他事件，核对编号、标题及当前起点。检查智能体列表、详情与移动抽屉中询价、比价图标的对应关系。页面单测另覆盖敏感字段、转交缺口、13 个已知身份及未知身份。
- 本机 `./scripts/check.sh full` 通过。Java 84 项无失败、错误或跳过，Rust 15 项、Bun 16 项、Vitest 47 项、启动器 7 项、部署检查 33 项通过。32 路同票付款只产生一份订单和一笔付款。Flyway 仍提示 PostgreSQL 19 超出已验证版本，Vite 仍提示部分构建产物超过 500 kB。
- 最终构建通过 27 项 Chrome 测试，另用 `scenarios60` 通过 19 个场景和多版授权。`late-browser` 验证撤销后补报的回执、原执行依据与冲突告警均可核对。

## EVID-80 · 调用链工作台

使用 agent_trust_test、独立 schema 与本地 Mock。运行上方完整验收时，关注以下入口。原型文件和示例数据不参与构建。

- 快速验证在 apps 执行 `bun run vitest run trace/src/protocol/steps.test.ts trace/src/protocol/foldSteps.test.ts`。检查未用输入、并行后继、执行依据和回执的先后顺序，以及不能折叠的分叉、风险和选中节点。
- 在运行中的独立栈执行 `(cd apps && STACK_UI_PORT=31842 bun run test:e2e external/workspace.spec.ts external/refocus.spec.ts)`。真实报告提供节点 ID，测试对照虚线端点和数量，检查展开后回执绑定的结论可见、末节点无预览。检查缩放、浏览器前后导航、慢响应、错误清屏、桌面侧栏、手机抽屉和专注模式。
- 清单专项 `python3 -B -m scripts.integration.manifest_test` 核对协议与契约版本和重启后的一致性。目录从平台读取当前登记，按动作名搜索，核对字段依据，再回到原事件。
- 对已有项目栈使用独立临时状态目录、schema 和 Vite 缓存。测试期间只复用构建产物，不向原任务写入测试样本。详见[工作台练习](../learning/49-trace-workspace.md)。

### 本地实测

- `./scripts/check.sh full` 通过。Java 71 项，失败、错误、跳过均为 0。Rust 14 项、Bun 16 项、Vitest 42 项、启动器 7 项、部署静态测试 33 项，双站构建和产物隔离检查通过。Flyway 仍提示 PostgreSQL 19 高于其验证版本，Vite 仍提示有大于 500 kB 的产物。
- 业务端 31842 与追溯台 31843 的 Chrome 全套 25 项通过。授权 v1 和 v2 的归属与连线按报告的事件 ID 判断。测试同时覆盖回执、确认、历史跳转、手机操作、虚线后继、单独展开执行段和慢响应乱序。首次新增专项发现旧样式覆盖了虚线间距，统一后通过。复看手机截图发现起点下缘被裁切，调整简略图层间距后再次跑工作台与原地切换 3 项，全部通过。增加起点上下边界均在画布可视区域的断言。
- 另用临时 schema 串行运行未知打印、迟到回执、缺失转交的新旧版本和真实 JVM 中断五项浏览器专项，全部通过。旧版使用本地保留的 `0bd90d1` JAR。核对敏感字段隐藏、当前缺口、历史可信签名与回执绑定，以及断线后旧结论清除。临时 Vite 缓存和启动目录沿用 EVID-79 的隔离方式。

## EVID-79 · 转交与历史追溯

基线 `0bd90d1`。本机 Java 25、PostgreSQL 19，限 agent_trust_test，使用本地 Mock。变更依据见 [ADR 0063](../adr/0063-transfer-integrity-and-historical-projection.md)。下表中的事件序号来自特定一次运行，并发询价的编号可能不同。测试按事件 ID 和真实绑定断言。

### 修复前后

|检查|基线复现|新版本实测|
|---|---|---|
|独立 QUOTE → ORDER，2 / 缺失 / 2|只读与签发均为 TRUSTED，原因 VERIFIED。lineage 为 VERIFIED / MISSING / UNRESOLVED，字段边界已报 MISSING_TRANSFER，主路径无缺口|只读与签发均为 INCOMPLETE，原因 INCOMPLETE。lineage 保持，主路径和边界各一处 MISSING_TRANSFER，首次偏移为空，无回执，不可再次确认|
|展开其他授权|真实 groups 函数把 grant2 的 owner 设为 grant1，第三版也归第一版|简略和详细模式保留各自授权节点。Chrome 双轮实测授权 #3 和 #51 分开，#51 连到第二轮首个结果 #55。两轮都向 A 支付 486 元，第二轮收款 #94 的运行凭证、签名结论和回执正确相连|
|旧回执中的未引用|历史夹具中 v1 的 b1 在 v2 形成后从默认图消失。只按动作选取又会误收 other1|同一旧链接在新授权前后、刷新及展开旁支后均见 B 家 459 元（本次 #18），它没有被提供给比价，未加入祖先。打印专项中 #6 被 #12 实际使用，对 #20 则为 UNUSED|

### 复现

1. 保留修复前基线的独立可执行 JAR。本次在改动生产代码前执行 `(cd backend && ./mvnw -DskipTests package)`，将产物复制到已忽略的 `.local/e79/base.jar`。不要用修复后的 JAR 充当旧版本。只需验收新查询时不需要基线 JAR。
2. 按上方命令串行构建和验收。快速定位可在 backend 跑 `./mvnw -Dtest=TransferIntegrityTest test`，在 apps 跑 `bun run vitest run trace/src/protocol/history.test.ts trace/src/protocol/DriftPanel.test.tsx`。
3. 新签发场景运行 `python3 -B -m scripts.integration.transfer_integrity --browser`。历史场景运行 `python3 -B -m scripts.integration.transfer_integrity .local/e79/base.jar --browser`。后者先在临时 schema 用旧 JAR 签发 TRUSTED，模拟执行方提交真实签名回执。随后停止智能体，改用新 JAR、公钥、只读连接，逐项比较事件、摘要、原始结论绑定、授权历史、字段图及偏移分析，仅新报告补出主路径缺口。
4. 在已启动的独立测试栈上运行 `(cd apps && STACK_UI_PORT=31842 bun run test:e2e external/history.spec.ts)`。确认旧回执、真实边端点和选中项。在完整图点节点进入事件追溯，在追溯图用鼠标和键盘切换起点。用 external/refocus.spec.ts 延迟一次响应，核对画布没有卸载、页面没有回到顶部、迟到响应不会覆盖新起点、复验失败后旧证据清屏。

### 节点切换追加验收

后续按点击节点直接换起点的交互复跑。独立本地栈 Chrome 23 项通过，覆盖简略和详细模式、旁支跨版切换、手动缩放、画布持续挂载、迟到响应隔离、历史导航和失败清屏。另跑未知打印浏览器专项，核对调用级未用关系。应用检查通过 Bun 16 项、Vitest 32 项和双站构建。下表保留首次验收记录。

### 本地验收记录

|命令组|结果|
|---|---|
|backend 的 `./mvnw spotless:apply`、`./mvnw verify`|71 项通过，失败、错误、跳过均为 0。含 16 项 TransferIntegrityTest，走真实 Review、Evaluation、反向追溯和 DriftEvidence 比较路径|
|apps 的冻结安装、check、test、build|Bun 16 项、Vitest 32 项，双站构建与产物隔离检查通过|
|`./scripts/check.sh full`|Rust 12 项、启动器 7 项、部署静态测试 33 项。覆盖真实签名、未知契约、故障拒付、跨进程只读复验、篡改拒绝和并发结算。转交专项加入 backend 组|
|`scenarios60`、结算 core / stress / reconfirm|14 项采购、5 项会议、多轮授权通过。32 路同票及异票、三轮各 32 用户、进程中断恢复、迟到回执、自然到期后再次确认通过。两次确认中仅第二张票据被使用|
|浏览器|22 项 Chrome 通过。另跑未知打印、迟到回执、转交缺失的新旧 JAR 四项浏览器专项，均通过。覆盖 1440、390 像素、键盘、链接刷新、详情选中、显式切换、授权和凭证连线|

环境记录：沙箱内 Bun 监听本地套接字返回 EPERM，在允许本地监听的环境复跑通过。原测试栈已占用默认目录和 Vite 命令锁，直接启动专项失败。本次用临时启动包装为 Vite 设置独立 cacheDir，沿用项目启动器的 start --no-build 和 stop，使用临时状态目录、临时 schema、31860 端口段、31841 业务接口和 31842 / 31843 两站。原测试栈和 PostgreSQL 保持运行。复现时可在未运行其他 Vite 实例的独立工作目录按标准命令启动。

新增浏览器用例首次在交接完成前记录了地址，已改为等图可见。一次运行中本机时钟跨越数小时，出现 Chrome 超时、MANIFEST_EXPIRED 和迟到回执快照断言失败。用新任务串行复跑通过，未放宽签名时限。最后一次布局文案改动触发 Prettier 换行检查，已修正。Flyway 的 PostgreSQL 19 版本提示和 Vite 大包提示仍在。未做公网部署、真实付款或模型调用。

## EVID-78 · 业务端演示首页

本机使用 agent_trust_test，`./scripts/check.sh full` 通过。在业务端 5173 和追溯台 5174 上运行 `(cd apps && STACK_UI_PORT=5173 bun run test:e2e)`，21 项 Chrome 测试通过。新增的 `apps/external/home.spec.ts` 检查三种比价示例、键盘和焦点、旧链接预填、修改需求、跳转目录和漏用低价的真实 Mock 结果。首页切换示例无 POST 请求。320、390、540、744、820、1024 和 1440 像素宽度均未出现页面横向溢出。

## EVID-81 · 链头验签

确认测试库为 `agent_trust_test` 后，在 backend 执行 `./mvnw -Dtest=VerifiedHeadsTest,VerifiedHeadsDatabaseTest test`。本机 PostgreSQL 19.0 上 7 项通过，无跳过。

- `VerifiedHeadsTest` 核对三项完整匹配、失败不缓存、按最近访问淘汰、公钥表实例隔离及验签期间其他线程仍可查询。
- `VerifiedHeadsDatabaseTest` 在回滚事务中加载根事件，追加请求后再加载两次。实际验签 2 次，锚点检查 3 次。逐一改动首条事件的内容、签名或公钥编号，均返回 `UNTRUSTED_EVIDENCE`，恢复原值后能重新加载。同步改写末条事件内容、事件摘要、历史摘要和任务头后，两次读取都重新验签并拒绝。
- 反向检查已还原。忽略缓存键中的签名时，两个测试类各失败 1 项。回放改为直接调用 `verify` 时，次数断言失败，实测 5 次。还原后 7 项再次通过。

本次 `./scripts/check.sh full` 通过。Java 62 项通过，无跳过。Rust、应用构建与测试、部署脚本测试、未知任务、跨进程重建、篡改拒绝和 32 路同票付款均通过。随后串行执行 `python3 -B -m scripts.integration.scenarios60` 和 `python3 -B scripts/settlement-scenarios.py crashes`，14 个采购和 5 个排期场景、多版授权、离线只读复验、平台两处和商户四处强退恢复均通过。

## EVID-77 · 双站实测

本机 macOS arm64。项目集群端口 55432 和 Podman 独立测试卷均使用 agent_trust_test。Chrome 使用正常栈端口 5173、5174。专项浏览器脚本与常规栈分开启动。以下结果只覆盖本地。

|命令或专项|本次结果|
|---|---|
|`./scripts/check.sh`、`./scripts/check.sh full`|通过。Java 54 项，跳过 0。Rust 12 项，启动器 7 项，部署静态检查 33 项。包含 32 路同票付款和仅公钥复验|
|`./scripts/check.sh frontend`|补充表单反例后单独复跑，Bun 16 项、Vitest 12 项通过。冻结依赖、两站根路径构建和 JS 产物隔离检查通过。Vite 仍提示主包超过 500 kB|
|`python3 -B -m scripts.integration.choices`|18 种原话，135 次表现组合全部通过。脚本直接读取业务端选项。检查 13 份清单的自报字段，使用真实签名上报、审批、申请和回执|
|`python3 -B -m scripts.integration.scenarios60`|原有 14 项采购、5 项会议、多轮授权和独立只读重建通过|
|`(cd apps && STACK_UI_PORT=5173 bun run test:e2e)`|18 项通过。包含 1440、390 像素两种宽度，检查教学页、订单、付款前后交接、字段图、键盘与抽屉、旧地址、跨会话拒绝、转交重试和故障清屏|
|打印、迟到回执、JVM 中断专项|分别用 `python3 -B -m scripts.integration.unknown_task --browser`、`python3 -B scripts/settlement-scenarios.py late-browser`、`python3 -B -m scripts.integration.isolated_apps --browser` 跑通|
|`python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar`|用真实 V23 JAR 创建的旧任务，通过原所有者会话交接后可读。V25、V23 只读回退、V25 仅公钥复验均通过|
|`python3 -B scripts/settlement-scenarios.py` 分别加 `core`、`stress`、`reconfirm`|同票和异票并发、三轮各 32 用户、平台和商户强退恢复、确认凭证过期后再次确认通过。另跑 `python3 -B -m scripts.integration.renew`，过期声明凭证续发与原件验签通过|

双主机演练按[部署说明](../deployment/DEMO.md)在新 evid77 目录准备测试身份，运行 `python3 -B deploy/local.py start --built`、发布包解包校验、SHA256SUMS、`python3 -B scripts/integration/evidence-edge-test.py`。分别运行 `python3 -B deploy/rehearse.py` 的 https、faults、rollback、backup。打包页面执行 `(cd apps && node check-demo.mjs)`。确认 localhost 和 trace.localhost 的 Cookie 具有各自的主机与路径，互访接口 404，所有 18 个容器的挂载、网络与故障恢复通过。坏包回退重建 17 个非数据库服务两次。五份加密归档还原后记录数、签名数和执行回执数分别为 614、614、23。

首次浏览器回归发现虚线后继未标出当前选中的详情。修复后单跑失败用例，再全跑。首次 HTTPS 演练发现交接页响应头重复，Caddy 改为最后覆盖。旧包因控制文件摘要不一致被回退演练拒绝，重新打包后通过。移除了旧首页、案例播放和石墨主题专属断言，保留真实付款、回执和旁支核对。两端部署检查仅覆盖本机模拟域名与 Caddy 路由，不含生产 DNS、证书、线上主机或远程 CI。

## EVID-76 · 签名与隔离验收矩阵

2026-12-25，macOS arm64。数据库和容器内的任务验证均限定为 agent_trust_test。只有专项脚本生成的临时 schema 会被回收。参考 [ADR 0061](../adr/0061-app-split.md)。

|设计项|覆盖和复现方式|
|---|---|
|1|isolated_apps.py 和 client_messages.py 用独立 OpenSSL 公钥核对数据库信封。renew.py 实际等待声明凭证到期，再独立验证第五类原件。|
|2|client_messages.py 检查双向身份冒用、停用密钥、签名域不符、过期及未知字段与拒收计数。把现用公钥移入 retired 再重启，可查旧历史且拒绝再次写入。RegistryTest 拒绝公钥重合。|
|3|scenarios60.py 的旧声明返回 409。isolated_apps.py 替换申请摘要、撤销版本时核对事件数不变。|
|4|client_messages.py 从 8 个线程提交同一报文，响应逐字节相等，仅有一个事件。换原文或抢占已存在任务号返回 409。|
|5|临时 schema 内修改、两两互换、删除原件，查询均返回 422，恢复后重读通过。|
|6|upgrade.py 在 V23 真实建单和付款，升级后原授权标为 PLATFORM_RECORDED，撤销标为 CLIENT_SIGNED。ClientAuditTest 验证禁止反向降级。|
|7|四声明三版授权的第一条撤销为 SUPERSEDED，指向下一条确认摘要。显式撤销为 CLIENT_SIGNED。|
|8|在临时 schema 回退 V23 只读查看新任务，再以 V25 仅公钥 JVM 复验新旧链头。独立打印和采购另核对完整报告。|
|9|两令牌各自可查，POST 查询返回 405，无签名消息被拒。另一浏览器的任务查询返回 404。|
|10|local_stack_test.py 检查应用环境。Podman topology 核对挂载和网络成员，向本项目数据库容器 IP 的 5432 端口实际连接均失败，追溯台也无法连接编排入口。|
|11|isolated_apps.py 将运行交给编排后强退业务端。追溯台读到订单已执行、付款等待确认。重启业务端确认后可从收款回执反查。|
|12|isolated_apps.py --browser 在两个页面都已显示执行回执后停掉真实 JVM，Chrome 验证不可用提示及旧结论清屏。|
|13|Bun 测试覆盖非 GET 拒绝、只接受查看凭据和不发 Cookie。Chrome 检查 Cookie 路径、跨应用导航、业务端 422 和两端 503。fault_check.py 使历史读取 SQL 失败或原件缺失，商户均不付款，台账逐字节不变。|
|14|full 保留 19 个场景、未知打印、真实并发、对账、字段图、偏移及授权历史。另跑 stress、reconfirm、打印与迟到回执 Chrome 专项和 12 个真实页面用例。|

在上面完整验收命令基础上补充以下步骤，旧 JAR 取升级前单独保管的本机构建。不得对真实部署使用这些脚本。

```sh
python3 -B -m scripts.integration.renew
python3 -B -m scripts.integration.isolated_apps --browser
python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar
```

## 已知限制

- 没有验证过正式域名、生产主机和真实付款。
- 在 4 核 Linux 容器中，三轮各 32 用户的压力专项曾出现 `EVIDENCE_REJECTED`，降到 16 用户后通过。同一专项在开发机通过，容器内的原因尚未确定。
- Flyway 对 PostgreSQL 19 有版本提示。Vite 提示主包超过 500 kB。

## EVID-82 · B1

本机 PostgreSQL 19 独立测试库，执行 `./mvnw spotless:apply` 和 `./scripts/check.sh full`（含 verify）通过。Java 80 项、Bun 16 项、Vitest 43 项。真实查询取消、超时、事务回滚和锚点两类错误通过。另用事务异常注入验证传播。隔离栈删除根事件的客户端签名后返回 MISSING 和事件 1，503 和 422 均未付款。已有 Vite 占用开发锁，独立栈改用构建产物，`python3 -B -m scripts.integration.browser external/apps.spec.ts external/workspace.spec.ts` 通过 Chrome 4 项，含 1440 和 390 像素。

## EVID-83 · B2

本机 PostgreSQL 19 独立测试库，执行 `./mvnw spotless:apply` 和 `./scripts/check.sh full`（含 verify）通过。另跑 `./mvnw clean verify`，Java 81 项全过。`python3 -B -m scripts.integration.key_retirement .local/b1-base.jar` 使用 96e8718 的 V25 JAR 写旧采购，升级 V26 后轮换查询方、退役商户、只读重启并比对三份报告。覆盖十个签名域缓存、边界相等拒绝、清单缺失和八种 HTTP 写入。授权批量写入仍为 4 条 SQL，13 条清单原件映射与回滚通过。EXPLAIN ANALYZE 读 13 行，task_contracts_pkey 位图扫描与 agent_contracts 哈希连接，单次 0.060 ms。未执行更早的 V23 专项。

## EVID-84 · B3

本机 PostgreSQL 19 独立测试库，执行 `./mvnw spotless:apply` 和 `./scripts/check.sh full`（含 verify）通过。另跑 `./mvnw clean verify`，Java 82 项通过。`python3 -B -m scripts.integration.contract_switch` 覆盖同身份整数和文本共存、旧清单拒绝、新授权绑定、旧票据拒绝错误类型并正常收尾、切回后跨进程逐份报告比对。未引入热更新。

## EVID-85 · B4

本机 PostgreSQL 19 独立测试库，执行 `./mvnw spotless:apply` 和 `./scripts/check.sh full`（含 verify）通过。`./mvnw clean verify` 83 项、Bun 16 项、Vitest 45 项。`scripts.integration.reconciliation` 连接真实平台和本机模拟执行方核对空台账、无配置、停机及错误身份。首次回归发现后续撤销改变旧回执时间标签，修复后原逐行断言通过。Chrome 验证 apps、workspace、authorization、cases、late-browser、未知任务和旧版转交缺口，含 390 像素对账。`python3 -B -m scripts.integration.transfer_integrity .local/e79/base.jar --browser` 验证历史可信和当前不完整并存。`python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar` 完成 V23 → V26 → V23 只读 → V26 公钥复验。自然过期用确定性时间边界测试，未等待一小时。后续运行 reconfirm 等待实际 60 秒凭证过期，验证续确认只关联新的凭证。

## EVID-86 · B5

本机 PostgreSQL 19 独立测试库，执行 `./mvnw spotless:apply` 和 `./scripts/check.sh full`（含 verify）通过。最终 clean verify 84 项，零失败、错误、跳过。Bun 16 项、Vitest 44 项，移除已删除业务判断模块的测试并加强真实订单断言。构建与包隔离、Rust 和部署脚本离线测试通过。按本文顶部命令串行验收，19 场景、多版授权、135 种签名组合、核心结算、未知打印、跨进程复验、补报、撤销与应用中断通过。Chrome 全套 27 项，复查桌面和 390 像素订单及历史授权。错选示例保留 459 元已引用，漏用示例保留 459 元未引用，较晚时段显示签名选择。

综合自审发现普通资源读取曾被误标为锚点读取，已按异常类型修正。V25 对比加入 B4 新投影的独立预期，仍对照全部旧字段。V23、V25、旧版转交缺口和当前 V26 均经独立进程复验。契约移出配置后再退役公钥的联合验证通过。额外 clean 命令首次遇到 zsh 括号解析错误，改为在 backend 单独执行后通过。

压力初测第 2 轮出现询价确认数不符，诊断发现 RESULT_UNKNOWN 后重试使个别任务有 5 次确认。按 ADR 0070 衔接模拟询价超时后重建 Rust release，原断言连续通过 3 套 stress，共 9 轮各 32 用户，每人三次询价确认和两笔签名执行。每套包括平台与商户故障恢复。未改变持久化同步、付款、并发量或断言。单机结果不能保证其他负载下无超时。Flyway 对 PostgreSQL 19、Vite 对大包有警告。未做生产升级、双主机 TLS 演练或远端 CI 验收。
