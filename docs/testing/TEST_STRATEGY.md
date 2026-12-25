# 版本 60 验收

当前入口见[脚本目录](../../scripts/README.md)。默认检查跑 3 个场景，提交检查和 PR 的后端组跑 5 个。原先独立的边界与停机测试共用一次采购，保留原件、越权、会话和账本断言。下方旧版全量计数是当时的记录。

## EVID-77 · 双站验收

本机 macOS arm64。项目集群端口 55432 和 Podman 独立测试卷均使用 agent_trust_test。Chrome 使用正常栈端口 5173、5174。专项浏览器脚本与常规栈分开启动。以下结果只覆盖本地。

|命令或专项|本次结果|
|---|---|
|`./scripts/check.sh`、`./scripts/check.sh full`|通过。Java 54 项，跳过 0。Rust 12 项，启动器 7 项，部署静态检查 33 项。包含 32 路同票付款和仅公钥复验|
|`./scripts/check.sh frontend`|补充表单反例后单独复跑，Bun 16 项、Vitest 12 项通过。冻结依赖、两站根路径构建和 JS 产物隔离检查通过。Vite 仍提示主包超过 500 kB|
|`python3 -B -m scripts.integration.choices`|18 种原话，135 次表现组合全部通过。脚本直接读取业务端选项。检查 13 份清单的自报字段，使用真实签名上报、审批、申请和回执|
|`python3 -B -m scripts.integration.scenarios60`|原有 14 项采购、5 项会议、多轮授权和独立只读重建通过|
|`(cd apps && STACK_UI_PORT=5173 bun run test:e2e)`|18 项通过。包含 1440、390 像素两种宽度，检查教学页、订单、付款前后交接、字段图、键盘与抽屉、旧地址、跨会话拒绝、转交重试和故障清屏|
|打印、迟到回执、JVM 中断专项|分别用 `python3 -B -m scripts.integration.unknown_task --browser`、`python3 -B scripts/settlement-scenarios.py late-browser`、`python3 -B -m scripts.integration.isolated_apps --browser` 跑通|
|`python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar`|用真实 V23 JAR 创建的旧任务，通过原所有者会话交接后可读。V24、V23 只读回退、V24 仅公钥复验均通过|
|`python3 -B scripts/settlement-scenarios.py` 分别加 `core`、`stress`、`reconfirm`|同票和异票并发、三轮各 32 用户、平台和商户强退恢复、确认凭证过期后再次确认通过。另跑 `python3 -B -m scripts.integration.renew`，过期声明凭证续发与原件验签通过|

双主机演练按[部署说明](../deployment/DEMO.md)在新 evid77 目录准备测试身份，运行 `python3 -B deploy/local.py start --built`、发布包解包校验、SHA256SUMS、`python3 -B scripts/integration/evidence-edge-test.py`。分别运行 `python3 -B deploy/rehearse.py` 的 https、faults、rollback、backup。打包页面执行 `(cd apps && node check-demo.mjs)`。确认 localhost 和 trace.localhost 的 Cookie 具有各自的主机与路径，互访接口 404，所有 18 个容器的挂载、网络与故障恢复通过。坏包回退重建 17 个非数据库服务两次。五份加密归档还原后记录数、签名数和执行回执数分别为 614、614、23。

首次浏览器回归发现虚线后继未标出当前选中的详情。修复后单跑失败用例，再全跑。首次 HTTPS 演练发现交接页响应头重复，Caddy 改为最后覆盖。旧包因控制文件摘要不一致被回退演练拒绝，重新打包后通过。移除了旧首页、案例播放和石墨主题专属断言，保留真实付款、回执和旁支核对。两端部署检查仅覆盖本机模拟域名与 Caddy 路由，不含生产 DNS、证书、线上主机或远程 CI。

## EVID-76 · 两轮审查后的复测

2026-12-25，本机 macOS arm64。使用本项目 PostgreSQL 19 的 agent_trust_test 和隔离的 Podman 演练卷。以下结果与下方原始拆分记录分开统计。

- 在项目根设置 `AGENT_TRUST_TEST_ONLY=1` 和 `AGENT_TRUST_DB_PORT=55432`，运行 `./scripts/local-db.sh start` 确认测试库。执行 `(cd backend && ./mvnw spotless:apply)`，全部改动后运行一次 `./scripts/check.sh full`。Java 54 项、Rust 11 项、Bun 14 项、Vitest 9 项、启动器 7 项、部署 33 项通过。另覆盖 14 个采购和 5 个排期场景、原件篡改、未知任务、并发结算和只读重建。
- 旧实现的多版本结果、字段链接、令牌故障、身份恢复、缓存与发布探针测试先失败。修复后逐项复跑。业务端确认运行后模拟 502，原界面未保留转交失败提示。新增 Chrome 用例分别拦截声明、授权、付款转交，检查原字节相同且不会重复提交业务操作。另用浏览器时钟推进检查运行凭证过期后重试入口消失。
- 使用下方端口和 `(cd apps && STACK_UI_PORT=31842 bun run test:e2e)` 跑真实栈，15 项通过。保留 /workbench 兼容跳转及其用例。多版本用例增加当前预算断言。打印、迟到回执、真实 JVM 停机清屏三个 Chrome 专项也通过。
- `python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar` 使用原 V23 JAR 和新 V24 JAR。只有旧会话时追溯请求返回 401，业务端读取原任务一次后，无需新建任务即可打开原执行报告，链头和事件编号不变，授权仍为 PLATFORM_RECORDED。随后只读回退和仅公钥复验通过。
- 生产模板与本机模板分别从运行时服务清单及网络集合计算。宿主模板为 17 个 Pod、32 个内部网络，本机为 18 个 Pod、35 个网络。对比两份 Caddyfile 的接口段，与审查基线逐字相同。用本机演练 HTTPS 请求两页 HTML、实际哈希 JS 和 CSS、固定名称文件、缺失资源以及两端 /agents，逐个检查实际缓存头。两份路由表的内部路径隔离测试通过。
- 追加运行 `settlement-scenarios.py stress`、`settlement-scenarios.py reconfirm` 和 `renew.py`。三轮各 32 用户、平台两处和商户四处强退、再次确认自然过期及声明凭证续发通过。
- 按顺序执行 `python3 -B deploy/local.py start --built`、`python3 -B deploy/pull/payload.py deploy/bundles/agent-trust-demo.tar.gz`、`(cd deploy/bundles && shasum -a 256 -c SHA256SUMS)`、`python3 -B scripts/integration/evidence-edge-test.py`、`python3 -uB deploy/rehearse.py all` 和 `(cd apps && node check-demo.mjs)`。全部通过。内部路由检查启动时两次首次连接尚未就绪，脚本按原逻辑等候后两份配置的 404 断言通过。坏候选包回退重建 17 个非数据库服务两次，数据库容器未换。加密恢复核对 1089 条事件、1089 个签名和 36 张回执，计数包含测试卷原有数据。最终停止演练，保留测试卷。
- 测试范围不含远程 CI、正式域名、生产环境或实际宿主机安装。宿主发布检查在临时目录模拟查询失败并验证回退；容器入口使用本机 Caddy 实测。没有删除旧站点目录或测试卷。

## EVID-76 · 分层复测

先用本项目测试集群，命令与下方 EVID-75 顺序相同。full 增加业务端验签、重放、原件篡改、查询令牌和故障演练。独立执行 `python3 -B -m scripts.integration.renew` 等待原声明凭证自然过期。所有跨进程脚本均要求当前 JAR、Rust release、apps 的冻结依赖。检查日志不要复制 Cookie、令牌或私钥。

已有项目集群使用测试模式启动，按本机集群设置端口。新 worktree 的首次独立初始化见 [README](../../README.md)。仅测试库可运行专项脚本。Maven、跨进程专项和浏览器栈共用构建产物，串行运行。

## EVID-76 · 本机验收矩阵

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
|8|在临时 schema 回退 V23 只读查看新任务，再以 V24 仅公钥 JVM 复验新旧链头。独立打印和采购另核对完整报告。|
|9|两令牌各自可查，POST 查询返回 405，无签名消息被拒。另一浏览器的任务查询返回 404。|
|10|local_stack_test.py 检查应用环境。Podman topology 核对挂载和网络成员，向本项目数据库容器 IP 的 5432 端口实际连接均失败，追溯台也无法连接编排入口。|
|11|isolated_apps.py 将运行交给编排后强退业务端。追溯台读到订单已执行、付款等待确认。重启业务端确认后可从收款回执反查。|
|12|isolated_apps.py --browser 在两个页面都已显示执行回执后停掉真实 JVM，Chrome 验证不可用提示及旧结论清屏。|
|13|Bun 测试覆盖非 GET 拒绝、只接受查看凭据和不发 Cookie。Chrome 检查 Cookie 路径、跨应用导航、业务端 422 和两端 503。fault_check.py 使历史读取 SQL 失败或原件缺失，商户均不付款，台账逐字节不变。|
|14|full 保留 19 个场景、未知打印、真实并发、对账、字段图、偏移及授权历史。另跑 stress、reconfirm、打印与迟到回执 Chrome 专项和 12 个真实页面用例。|

在下面完整验收命令基础上补充以下步骤，旧 JAR 取升级前单独保管的本机构建。不得对真实部署使用这些脚本。

```sh
python3 -B -m scripts.integration.renew
python3 -B -m scripts.integration.isolated_apps --browser
python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar
```

### EVID-76 实测与限制

- 后端 clean verify 和 full 均通过。Java 53 项、Bun 11 项、Vitest 7 项、Rust 11 项、本地启动 5 项和部署 28 项。原 3 个代理单测和原 Java 会话限流、套接字用例迁至 Bun。保留错误状态、请求大小、字节一致、时间窗口及拒绝覆盖普通文件的断言。
- 首轮撤销把空对象误当凭证，修复后重跑。键盘定位曾偶发失败，增加图选中项同步、可见和焦点断言后专项连过 3 次。迁移后的 12 项 Chrome 全过。真实 JVM 停机、打印和迟到回执 Chrome 专项另跑。stress 的三轮 32 用户与六处强退、reconfirm 的自然到期均通过。
- 隔离 Podman 中 18 个应用容器上限合计 3008 MiB。24 次读取、8 并发后采样含基础设施 357.71 MiB，业务端 8.84 MiB、追溯台 10.01 MiB。各应用容器不同时刻的峰值之和 388.84 MiB，不能当作同一时刻峰值或生产容量。第一次无效凭证的 401 被转为 502，修正转发后保留原断言。平台恢复时出现过短暂 503，已缩短容器名称缓存并检查当前 JVM 健康状态。
- `python3 -B deploy/local.py start --built` 后执行发布包解包检查、SHA256SUMS、`python3 -B scripts/integration/evidence-edge-test.py`、`python3 -uB deploy/rehearse.py all` 和 `(cd apps && node check-demo.mjs)`。坏包恢复时重建 17 个非数据库服务两次，数据库容器不变。独立恢复计数为 563 个事件、563 个签名、19 张执行回执。站点的 1440、390 和 320 像素 Chrome 演示通过。V23 到 V24 是本机 JVM 与 PostgreSQL 临时 schema 的演练，容器坏包回退使用相同迁移集合。
- 仅限本机。未跑远程 CI、正式域名和宿主机系统服务。Flyway 对 PostgreSQL 19 有版本提示，Vite 对超过 500 kB 的主包有提示。

## EVID-75 · 按改动选择测试

|使用时机|命令|覆盖范围|
|---|---|---|
|日常开发|`./scripts/check.sh`|Java、应用服务端与页面单测、本地启动器，单个隔离栈跑标准采购、调高金额和正常会议|
|提交前或修改签名、授权、存储|`./scripts/check.sh full`|替代日常命令。沿用 CI 各子命令，覆盖登记与轮换、5 个代表场景、独立重建、未知打印、篡改、故障拒付和 32 路同票付款|
|19 场景和多轮授权专项|`python3 -B -m scripts.integration.scenarios60`|14 组采购、5 组排期、扩权和只读重建|
|订单和异票结算专项|`python3 -B scripts/settlement-scenarios.py core`|含迟到回执、多次结论及同票异票付款|
|并发、补报与进程恢复|`python3 -B scripts/settlement-scenarios.py stress`|接在 full 后，只跑三轮各 32 用户及六处强退，避免重复场景与基础结算|
|凭证到期与续确认|`python3 -B scripts/settlement-scenarios.py reconfirm`|等待首张凭证自然到期，约一分钟|
|工作台|在真实栈执行下方 Chrome 命令|保留主路径、旁支、结论绑定、来源、字段图、历史授权、偏移、访问控制和过期响应隔离|

`check.sh backend` 仍跑完整后端组，`check.sh all` 兼容 full。旧的 `settlement-scenarios.py all` 仍可单独使用。命令之间共用 backend/target，请勿同时执行。日常与 full 都包含 Maven verify 和应用单测。Rust 专项、页面生产构建、部署检查和并发付款放在 full。包名变更后可先清理 target。

### 依次运行完整验收

```sh
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432
./scripts/check.sh full
python3 -B -m scripts.integration.scenarios60
python3 -B scripts/settlement-scenarios.py core
python3 -B scripts/settlement-scenarios.py stress
python3 -B scripts/settlement-scenarios.py reconfirm
python3 -B -m scripts.integration.unknown_task --browser
python3 -B scripts/settlement-scenarios.py late-browser
export AGENT_TRUST_BASE_PORT=31860 AGENT_TRUST_HTTP_PORT=31841 AGENT_TRUST_UI_PORT=31842
python3 -B scripts/local-stack.py start --no-build
(cd apps && STACK_UI_PORT=31842 bun run test:e2e)
python3 -B scripts/local-stack.py stop
./scripts/local-db.sh stop
```

### 数量、取舍与实测

按各框架展开后的用例数统计，参数化变体按实际运行次数计。19 个协议场景、独立脚本、压力轮次与强退点另列，不重复计入。

|测试框架|精简前|精简后|
|---|---:|---:|
|Java / JUnit|102|51|
|前端 / Vitest|30|10|
|Chrome / Playwright|46|10|
|Rust / Cargo|11|11|
|部署 / unittest|51|27|
|本地启动 / unittest|8|5|
|合计|248|114|

删除 134 项，约 54%。减少同一签名字段的逐项变体、重复的手写报告、案例和教学页的多尺寸重复回放、部署命令细节与健康检查样例。保留真实签名回执的 11 项拒绝探针、数据库事务及锁检查、原始字节向量、脱敏、任务隔离和回执恢复。标准采购保留六个关键执行点，其他普通事件每种取一个代表。其余场景验证末次申请、回执或失败。部署预检分支、界面组合和单字段变异覆盖相应减少。下方旧任务中的命令、路径和计数仅代表当时版本。

2026-12-25，本机 PostgreSQL 19 的 agent_trust_test 实测。相同工作区、同一集群，逐次运行并记录墙钟时间。

- 修改前 `time ./scripts/check.sh` 通过，81.08 秒。修改后默认检查通过，14.99 秒，缩短约 82%。日常版减少了启动次数和集成路径，不能把差值当作平台运行性能的提升。
- `./mvnw spotless:apply` 和 `./mvnw clean verify` 通过，Java 51 项、零跳过。精简时修复了两处 Python 测试导入及断言缩进问题。
- `time ./scripts/check.sh full` 通过，68.79 秒。19 场景、未知任务、仅公钥跨进程复验、五类篡改拒绝、32 路订单和两类 32 路并发付款通过。CI 的 backend 参数仍对应这一组后端测试。
- `time python3 -B scripts/settlement-scenarios.py stress` 通过，24.81 秒。三轮各 32 用户和六处强退恢复通过。本轮未重跑独立双确认自然到期、打印及迟到回执浏览器专项。
- 真实栈 `STACK_UI_PORT=31842 bun run test:e2e` 10 项全过，耗时 37.2 秒。上一轮 46 项的记录为 2.2 分钟。

## EVID-74 · 数据库访问重构

2026-12-25，macOS、Java 25、PostgreSQL 19。仅连接项目既有测试集群中的 agent_trust_test。数据库集成测试使用测试库与事务回滚，独立 JVM 测试使用临时 schema，常规浏览器使用 local_stack。复现顺序见上方命令。

- `./mvnw spotless:apply` 和 `./mvnw clean verify` 通过。日常检查时有 100 项 Java 测试，随后只补充了双连接锁和批量授权两项测试。最终 Java 102 项全部通过，零跳过。生产源码与浏览器及独立进程验收时一致。
- 真实 JdbcClient 计数结果为 17 个锚点任务分两批执行 10 次读取，任一任务原文被修改即拒绝。13 个参与方一次读取，写一版含 13 份契约的授权共 4 次写入。两个字段的盐一次写入，事务回滚后查不到任务。独立连接在登记事务内无法获得同名咨询锁，事务回滚后可获得。
- `./scripts/check.sh` 通过。前端构建、格式检查和 30 项单测，Rust 11 项、启动脚本 8 项、部署静态检查 51 项通过。13 个独立身份、8 种登记拒绝、19 个采购与排期场景、仅公钥跨进程复验、未知打印和五类篡改拒绝通过。
- `settlement-scenarios.py all` 通过。32 路订单、同票与异票各 32 路付款、三轮各 32 用户并发、平台两处和执行方四处强退均通过。并发数、时限和断言未改。另跑双确认自然到期，#42 和 #43 中只有后者关联到 #47。
- 常规真实测试栈 Chrome 46 项全部通过（2.2 分钟），另跑独立打印和迟到回执 Chrome 专项通过，覆盖敏感字段、下游申请共享、旧授权、冲突和后续拒绝。
- 分包期间修复了导入和可见性错误，重新 clean 构建消除了增量编译残留。首次独立 JAR 验收发现监听线程无法从默认上下文加载 SQL。改为使用应用类加载器，增加 SqlTest 后重跑独立进程验收通过。
- [数据库执行计划](../database/DATABASE_DESIGN.md#本机实测)采用 local_stack 的只读实测。未连接开发或生产数据库，未部署，未变更迁移。

## EVID-73 / A6 与 R8 本地验收

本轮使用已有项目 PostgreSQL 19 测试集群的 55432 端口，仅访问 agent_trust_test。独立脚本各用临时 schema，工作台使用 local_stack。下列命令给出精简复现顺序。双确认实测时直接在脚本的 running 上下文调用 renewed_confirmation 并补跑 REPRICE_ON_APPROVAL，现可单独用 reconfirm 复现。

```sh
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw clean verify)
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test)
python3 -B scripts/settlement-scenarios.py reconfirm
./scripts/check.sh
python3 -B scripts/unknown_task.py --browser
python3 -B scripts/settlement-scenarios.py late-browser
export AGENT_TRUST_BASE_PORT=31860 AGENT_TRUST_HTTP_PORT=31841 AGENT_TRUST_UI_PORT=31842
python3 -B scripts/local-stack.py start --no-build
(cd frontend && STACK_UI_PORT=31842 bun run test:e2e external/drift.spec.ts external/field-graph.spec.ts external/backward.spec.ts)
python3 -B scripts/local-stack.py stop
./scripts/local-db.sh stop
```

- R8 等待旧凭证自然到期。实测同一申请保留确认 #42 和 #43，只有 #43 直接关联回执 #47，从回执也定位到 #43。复用凭证发起另一申请没有新增直接确认。
- Java 95 项通过，零跳过。前端构建通过，有 Vite 分包大小提示，单测 30 项通过。日常检查通过，包含 19 个业务场景、跨进程仅公钥复验、五类篡改拒绝、32 路订单与同票和异票各 32 路付款。
- 在 #39 首次定位到收款方 A/A/B、调高金额 48600/48600/48900、调低金额 48600/48600/48500。正常付款、业务错选和成功重试没有误报字段偏移。独立打印验证两处分支首次偏移、共享下游申请、恢复原值、敏感字段隐藏和重启后结果一致。
- 常规栈定向 Chrome 12 项通过，覆盖浅色桌面、390px 石墨、定位签名事件、键盘和字段切换。独立打印、迟到回执两项浏览器专项另行通过。
- 首次日常检查在指定字段查询遇到 HTTP 500。明确可空授权版本类型并清理旧编译产物后，重新运行 clean verify 和日常检查通过。独立打印页面初测发现字段问题重复展示，调整后已复验。
- 按本轮精简范围，未执行完整 settlement-scenarios.py all、三轮 32 用户压力、六处强退及全量浏览器套件。以上均为本地结果。

## EVID-72 / A5 本地验收

2026-12-25，macOS、Java 25、PostgreSQL 19。使用已有项目测试集群，实际端口 55432，数据库仅 agent_trust_test。独立进程使用临时 schema，常规浏览器使用 local_stack。沿用下方 A4 的全部命令，独立打印和迟到回执两项浏览器专项须在常规 Vite 启动前串行执行。独立测试会话通过本地管道传递，不写入仓库。

```sh
python3 -B scripts/settlement-scenarios.py late-browser
# 可单独重跑两项真实栈多版本页面测试，需先按下方步骤启动常规测试栈
(cd frontend && STACK_UI_PORT=31842 bun run test:e2e external/authorization.spec.ts)
```

- R6、R7 先复现。修正最初测试夹具的参数数量后，A4 上 5 项中 3 项因失败码节点缺失抛错，重复但有效的输入被误判 MISSING，真实缺失的对照项通过。修复后 FieldReferenceTest、FieldGraphTest、FieldProvenanceTest 共 18 项通过。独立签名打印、五类原件篡改与 RETRY_A 通过后才进入 A5。
- 扩充 revisions 后，旧构建首先失败于声明缺少 authorizationEventId。最终 140 条事件中声明 v1、v3、v4 分别对应授权 v1、v2、v3。v2 声明使用两家询价计划且仅记录，不改变三家调用的历史统计。旧付款回执 #46 和新付款回执 #96 分别引用 #45、#95。第三轮付款申请没有签名查询，未虚构结论。
- `./mvnw spotless:apply` 和 `./mvnw verify` 通过，Java 89 项、跳过 0。AuthorizationHistoryTest 对授权 ID、任务、版本、请求与声明摘要、冻结入口契约做独立负例。测试用不同观察时点区分凭证到期与授权到期，没有等待一小时或修改签名时间。过期观察不改变授权事实。
- `bun install --frozen-lockfile`、`bun run build`、`bun run test` 通过，前端 28 项。Vite 仍提示主包超过 500 kB。完整 `./scripts/check.sh` 通过，含 Rust 11 项、启动器 8 项、部署静态 51 项。
- `python3 -B scripts/scenarios60.py` 的 14 个采购与 5 个排期、四声明三授权及只读复验通过。关闭智能体，仅保留公钥启动只读 JVM。完整报告和字段图、授权关联、执行依据一致，数据库事件数、签名、历史摘要、授权行与商户台账比较不变。独立运行 `python3 -B scripts/unknown_task.py` 和带 --browser 的专项通过，覆盖失败码、重复计算输入、未知业务、敏感别名、多个结论和五类篡改拒绝。
- `python3 -B scripts/settlement-scenarios.py all` 通过。覆盖撤销后补报、换版后旧回执与冲突、同次查询三份答复、同票异票 32 路付款、32 路订单、三轮各 32 用户与六处强退恢复。单独的 late-browser 通过真实 Chrome 核对旧依据、当前版本、执行方报告时间、收件时间及后续冲突。
- `STACK_UI_PORT=31842 bun run test:e2e` 常规 Chrome 43 项通过，含桌面浅色与 390px 石墨主题、键盘、未形成授权的声明、版本切换、只读操作隔离、历史定位、执行依据、字段图返回、刷新与复验失败清屏。多轮样例的补充请求与扩权使用已有 API 准备，没有新增审批表单。测试后只关闭本轮启动的进程。

未进行真实支付、开发库迁移、远端部署、性能基准、任意历史时点策略回放或真实等待授权自然过期。

## EVID-71 / A4 本地验收

2026-12-25，macOS、Java 25、PostgreSQL 19。使用现有测试专用集群和临时 schema，浏览器常规栈使用 local_stack。先执行独立打印浏览器专项，结束后再启动常规栈，避免同时占用 Vite 项目锁。

```sh
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test)
./scripts/check.sh
python3 -B scripts/scenarios60.py
python3 -B scripts/unknown_task.py
python3 -B scripts/unknown_task.py --browser
python3 -B scripts/settlement-scenarios.py all
export AGENT_TRUST_BASE_PORT=31860 AGENT_TRUST_HTTP_PORT=31841 AGENT_TRUST_UI_PORT=31842
python3 -B scripts/local-stack.py start --no-build
(cd frontend && STACK_UI_PORT=31842 bun run test:e2e)
python3 -B scripts/local-stack.py stop
```

- A3 基线新增 5 项测试中 3 项先失败，分别复现双敏感、混合候选的泄露以及缺失的动作引用不可定位。两项显式选择用例原本就正确。旧 Python 断言另复现了 MISSING 计算字段被要求为 UNRESOLVED。修复后保留 AGENT_COMPUTED 和缺口。新增两份敏感结果后，原盐计数测试失败，改为同时检查最初两份独立盐及全任务四份独立盐。
- 最终 Java 77 项、跳过 0，前端 25 项，完整 check.sh 通过，含 Rust 11 项、启动器 8 项、部署静态 51 项。FieldGraphTest 验证敏感性、确认参数过滤、计算缺失、未声明和环拒绝，前端单测验证菱形、多字段共享、乱序、缺失目标和环。构建仍有 Vite 主包大于 500 kB 的提示。
- 14 个采购和 5 个排期场景全部通过。一次标准采购的付款金额图有 12 个节点、11 条边，#46、#39、#36、#31、#27、#16 构成逐跳金额链。#16 的三个 self 输入分别关联 Merchant 工具回执字段。正常日历 #31 的 start 反查 #26、#22，再连到 #11、#13、#15 的 busy 和 #20 的三个参数，共 9 个节点、8 条边。并行序号只用于描述这次观测。
- 独立打印 CHECK 契约覆盖多候选、self 改名、菱形共享及下游继续复制的缺口。完整报告等值比较包含字段图。采购撤销后停止智能体，仅平台公钥和只读 JVM 重启，历史摘要、事件数、原始签名、授权报告、商户台账一致。未知任务五类篡改仍被拒绝。A1–A3、R1–R3、同次多结论、11 项绑定拒绝、迟到回执、32 路订单、同票异票付款、三轮各 32 用户、六处强退恢复均通过。
- 常规 Chrome 41 项通过。新增 4 项覆盖收款金额、实际见证、跨事件选字段、原执行点、执行依据、链接与刷新、错误清屏、日历六路汇合、偏移、键盘、浅色和 390px 石墨主题。独立打印 --browser 另跑真实只读栈的敏感别名、原始字段、四类缺口和菱形图。首次与常规栈同时启动触发 Vite 锁，改串行后通过。该脚本通过本地管道传递临时测试会话。测试后已关闭本轮启动的服务。

未执行远端部署、生产迁移、性能压测或历史旧凭证泄露样本重放。未引入新的业务判定。

## EVID-70 / A3 本地验收

2026-12-25，macOS、Java 25、PostgreSQL 19。已有集群沿用下方 A1 测试专用命令，设置 AGENT_TRUST_TEST_ONLY=1 和实际端口 55432，数据库仅 agent_trust_test。专项使用临时 schema，浏览器使用 local_stack。只关闭了本轮启动的服务。

- 先在 A2 构建运行新增标准采购断言，实际失败于缺少 provenance。旧前端新增 4 个渲染用例全部失败。实现过程中修复了 Jackson 输出副本的节点类型、TypeScript 类型导入问题。
- 后端 `./mvnw spotless:apply`、`./mvnw verify` 通过，68 项、跳过 0。FieldProvenanceTest 覆盖相同值多候选、未用输入、见证与字段改名、转交和结果分别偏移、偏移后复制、外部来源、缺失、歧义与版本隔离。
- 前端 `bun install --frozen-lockfile`、`bun run build`、`bun run test` 通过，23 项。Vite 仍提示主包超过 500 kB。根目录 `./scripts/check.sh` 通过，含 Rust 11 项、启动器 8 项、部署静态测试 51 项。
- `python3 -B scripts/scenarios60.py` 与 `python3 -B scripts/unknown_task.py` 通过。14 个采购和 5 个排期场景继续核对原结论及 A1、A2 关系。scripts/field_provenance.py 额外核对来源。一次日常检查中，付款 #46 的 payee 来自编排方登记 #10，amountMinor 是询价 A 在 #16 的计算声明，priceMinor 在 #16 内由 Merchant 见证。另一次为登记 #14、询价结果 #20，断言使用真实引用而非固定序号。
- 打印任务新加两次签名转交。首次将 copies 从 2 改为 3，结果返回 2，第二次继续复制 2。两跳核对都为 VERIFIED，转交分别为 DRIFT、MATCHED，实际来源持续为 UNRESOLVED。note、公开别名及后续差异的两侧未泄露原值。五类原件篡改均拒绝。停掉所有智能体，公钥只读 JVM 重启，采购和打印报告含字段来源逐项相同，标准采购另比对事件数、原签名和商户台账。
- `python3 -B scripts/settlement-scenarios.py all` 通过，保留多结论绑定、迟到回执、32 路订单、同票与异票各 32 路付款、三轮各 32 用户、平台两次与商户四次强退恢复。R1、R2 的尝试状态与等待回执断言、R3 的展开旁支布局单测通过。
- `STACK_UI_PORT=31842 bun run test:e2e` 真实栈 Chrome 37 项通过。新增 3 项验证键盘定位调用和询价结果、保持起点和返回签名结论、中文与原字段偏移、桌面浅色和 390px 石墨主题。敏感值通过真实打印 API 和两种显示模式的组件渲染测试核对，未在 Chrome 注入测试打印会话。

未做多来源字段图、隐式信息流分析、性能基准或部署。

## EVID-69 / A2 本地验收

2026-12-25，macOS、Java 25、PostgreSQL 19，使用下方 A1 的测试专用环境和命令，数据库实际端口 55432，浏览器端口 31842。只使用 agent_trust_test、脚本临时 schema 和 local_stack。验收后已关闭本轮启动的服务。

- 先用 A1 构建在独立进程中复现 R1 和 R2。异票尝试错误共享 EXECUTED，可信答复后撤销再查询使等待回执的状态消失。前端新增的三项测试在旧实现失败，覆盖同次尝试折叠，以及 PROVIDED 和 UNUSED 遮蔽授权边。修复后通过。开发中还修正了否定结论测试夹具的事件输出和前端测试样例缺少的报告字段。
- `./mvnw spotless:apply` 与 `./mvnw verify` 通过，64 项、跳过 0。ExecutionBindingsTest 的 24 项直接调用绑定逻辑，覆盖缺失、重复、顺序、非可信答复、任务、主体、票据、申请、尝试、参数、授权、动作、时间边界及签发前历史摘要等。它们与外层原件损坏测试分开。
- `bun install --frozen-lockfile`、`bun run build`、`bun run test` 均通过，前端 19 项。Vite 仍提示主包超过 500 kB。完整 `./scripts/check.sh` 通过，含 Rust 11、启动器 8、部署静态 51 项。
- `python3 -B scripts/scenarios60.py` 通过 14 个采购和 5 个排期场景。一次标准任务的接单结论 #35 → 回执 #36、收款结论 #45 → 回执 #46，原始信封摘要前 12 位分别为 0aa1c4b85ec1、4b8a1c208df3。每次新建任务会不同。核对数据库 signed_reply 原字节及前一事件 history_hash。执行后撤销授权，再停止所有智能体，用仅含公钥的目录和只读连接重启 JVM。完整报告与撤销后快照相同，事件数、签名和商户台账不变。
- `python3 -B scripts/unknown_task.py` 通过。独立打印三份查询依次为 #9 INCOMPLETE、#11 VERIFIED、#14 EXECUTION_CONFLICT。只有 #11 进入回执上游，其他两条及冲突为辅助事实。过期后只读重启仍精确匹配，原五类篡改均返回 422，敏感参数未公开。
- `python3 -B scripts/settlement-scenarios.py all` 通过。新增 verdict_binding.py 使用独立测试身份签署协议消息，验证同次两份可信答复后撤销再查询、11 份不一致声明被拒、较早答复在窗口内的迟到回执仍可接收。该用例是协议测试，不产生真实付款。另核对真实模拟商户 32 路订单、同票和异票各 32 路付款、三轮 32 用户、平台两处和商户四处强退。32 张异票只有回执所属的尝试为 EXECUTED，其他 31 张为 REQUEST_RECEIPTED，不增加缺口。
- `STACK_UI_PORT=31842 bun run test:e2e` 真实栈 Chrome 34 项通过。追溯专项 5 项覆盖两级执行依据、摘要与双向跳转、未获授权的无回执查询、旁支、辅助证据、键盘、刷新、重开、错误清屏、浅色和 390px 石墨主题。多份可信答复和三次查询的绑定由后端真实协议专项验证，未在浏览器单独构造这两类任务。

未执行远端部署、真实支付、开发库迁移或性能基准。

## EVID-68 / A1 本地验收

2026-12-25，macOS，Java 25，PostgreSQL 19。仅使用当前项目现有的 agent_trust_test、临时 isolated_* 以及浏览器专用 local_stack。已有集群用以下命令。首次按文档指定 55433 时，本地启动脚本读入项目配置后实际监听 55432，Maven 因拒绝连接失败。核对项目进程监听端口和测试库名后统一为 55432，未改本机配置。

```sh
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply && ./mvnw verify)
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test)
./scripts/check.sh
python3 -B scripts/settlement-scenarios.py all
# 单独复跑时仍需已构建的 JAR 和 Rust release
python3 -B scripts/scenarios60.py
python3 -B scripts/unknown_task.py
export AGENT_TRUST_BASE_PORT=31860 AGENT_TRUST_HTTP_PORT=31841 AGENT_TRUST_UI_PORT=31842
python3 -B scripts/local-stack.py start --no-build
(cd frontend && STACK_UI_PORT=31842 bun run test:e2e)
python3 -B scripts/local-stack.py stop
```

- 完整日常检查通过。Java 40 项，跳过 0，Rust 11 项，前端 16 项，启动器 8 项，部署静态 51 项。首次演练测试的旧响应缺少 backwardTrace，补齐样本并加错焦点反例后全量复跑通过。Vite 仍有主包大于 500 kB 的提示。
- scripts/backward_trace.py 由 14 个采购、5 个排期场景共用，复核公共字段、互斥分组、方向、共享输入、选择、失败、重试和版本。标准采购另遍历全部事件，重复查询付款回执并比较完整追溯。首次断言误把 VERDICT 当作有 used 的结果，并遗漏越权付款的 MISSING 字段，按实际协议增加专门断言后通过。该申请仍按原顺序给出 NOT_AUTHORIZED。
- 独立打印任务另测到期沉默、合法重试、转交后未使用、同一尝试三次查询、脱敏、404。以 verify-only、公钥、只读连接、关闭迁移和采集监听的模式重启，事件查询结果一致。分别篡改原文、声明原件、授权、事件输出和契约清单，任务及事件接口均拒绝并返回 422。
- 额外独立实验在临时 schema 完成标准付款，停止所有模拟智能体，只读重启 JVM。对同一个回执比较重启前后完整 backwardTrace，以及数据库事件数与按序签名聚合，均一致。47 条中起点 1、祖先 35、辅助 9、旁支 2，路径缺口 0。
- 完整结算专项通过。32 路订单，同票、异票各 32 路付款，三轮各 32 用户，平台两处与商户四处 SIGKILL 恢复，沿用原副作用断言。
- 真实栈 Chrome 33 项通过。新增 external/backward.spec.ts 的 4 项覆盖申请、查询、回执、切换和折叠证据、直链与剪贴板、刷新、前进后退、错误任务、其他所有者、无效 ID、乱序响应、键盘、390px 石墨与桌面浅色。模拟 422 验证清屏，真实篡改由上述跨进程测试覆盖。首轮修正两个定位器，并根据截图调整移动端字号、连线和起点定位。
- 未运行容器部署、真实执行、原开发库升级和性能基准。结论查询只按已知关系展示，未验收 A2。

## EVID-67 开发机复验（合入 UI-67 前）

- macOS、Java 25、PostgreSQL 19。使用已有的 `agent_trust_test`，`./mvnw clean verify` 将测试库 public 从 V18 升到 V23。Java 38 项全部通过，无跳过。检查构建后的 JAR，14 个新类型齐全，无旧类残留。
- `AGENT_TRUST_TEST_ONLY=1 ./scripts/check.sh` 通过。含 Java 38 项、Rust 11 项、前端构建和 6 项单测、启动器 8 项、部署脚本 51 项。两种启动顺序、19 个场景、独立打印和五类篡改通过。跨进程回归使用临时 schema。
- `python3 -B scripts/settlement-scenarios.py all` 通过。核对 32 路订单、同票和异票各 32 路付款、三轮各 32 用户以及平台两处和商户四处强退恢复。开发机通过不能确定 EVID-66 的容器失败原因。
- 在临时 schema 上运行本地栈和 `bun run test:e2e`，Chrome 22 项通过。单独复跑 `python3 -B scripts/unknown_task.py`，确认重启后从事件编号查到的报告与任务报告仅焦点不同，不存在的事件返回 404。
- 未连接开发库，未运行远端 CI、容器部署或真实模型。

## 本机独立验证

- 基线 18a4929 日常检查通过。过渡版本旧前端 60 项单测通过，不能代表接口兼容。删除旧场景模块后按新协议和真实浏览器回归。
- Schema 和严格解析见 ContractTest，15 份共享签名样例见 ProtocolTest 和 Rust v60。前后启动、重放、冒用、超限、未批准和重启复查见 manifest_test.py。
- scenarios60.py 实跑 14 组采购与 5 组排期。逐项断言以[预期表](../SELF_DESCRIPTION.md#93-场景的预期结果)和 ADR 0045 为准。补充原文、授权收紧、扩大、旧摘要冲突与撤销另测。
- unknown_task.py 在测试目录临时批准打印契约，验证独立入口、敏感值、跨进程复验与五类篡改。全程使用临时 schema 和临时密钥。
- V22 空库、V18 造数升级见 MigrationTest。另对已有 V21 本地测试 schema 的任务编号与链头、契约摘要、事件摘要排序聚合，升级前后分别为 14、13、535 条，数量和聚合值相同。
- 真实 Chrome 检查浅色、石墨、键盘、320/375/390 像素、案例、教学页、会话和失败状态。临时移除 demo.ts 后构建与纯原文查询、重载通过。
- 首次后端测试遇到监听端口冲突、旧凭证超期及历史架构名单不符。改动态端口并更新唯一 GET 客户端名单后复验。备份测试补齐新目录，Rust 独立进程测试显式传入契约和临时端口。没有运行远端 CI、容器部署、正式备份还原或真实模型。

## UI-67 的实测

开发机，独立端口与独立数据库的真实栈，2026-12-24。

- 前端单元 16 项、Chrome 29 项、`check.sh frontend` 与 `check.sh deploy` 通过。
- Chrome 覆盖五个案例、付款再次确认、撤销、对账失败、证据复验失败、两套主题、键盘和 375、390 像素。首页写定的三种结果与真实运行逐一对照。
- 首轮截图发现石墨主题的图上文字与底色相近，修复后加入颜色断言。过程中三项失败来自断言本身，改写后通过。
- 临时移除 demo.ts、names.ts、telling.ts 后，构建、原文下单、再次确认付款和智能体页通过，界面显示原始名称。
- 后端与智能体代码未改，没有重跑 Java 与 Rust 测试。`check-demo.mjs` 已更新文案但未运行打包演示。新页面的 Caddy 路由只过静态测试，没有实际部署。

## EVID-66 审查后的实测

4 核 Linux 容器，独立 PostgreSQL 19，2026-12-24。

- Java 38 项、Rust 11 项、前端单元 6 项、启动器 8 项、部署静态测试 51 项、Chrome 22 项通过。
- manifest_test.py 增加更换公钥后重新登记，scenarios60.py 增加撤销后以相同范围重新授权。两项在修复前均失败，修复后通过。
- 19 个场景、独立打印任务与五类篡改、32 路订单、同票和异票各 32 路付款、6 次强退通过。
- **未通过：** `settlement-scenarios.py burst` 的三轮 32 用户在该容器中出现 `EVIDENCE_REJECTED`。修改前的 7fd2607 在同一容器连跑两次也失败。同一脚本改为 8 和 16 用户时各三轮通过。推测是核数不足触发调用时限，需在原来的开发机上复验。
- 未运行远端 CI、容器部署、正式备份还原或真实模型。

## EVID-65 的实测（开发机记录）

核心 Java 39 项，full 40 项，Rust 54 项，前端单元 9 项，Chrome 22 项，启动器 8 项，部署静态测试 51 项。旧测试中与删除的实现绑定的夹具、界面与历史协议用例不再计数。最终覆盖范围以现有断言为准。

8 个独立 PostgreSQL 会话在栅栏后同时写同一键，最初使用仅针对主键的冲突处理，在组合唯一索引处失败。测试夹具改为处理该表全部唯一约束，仍要求 8 个不同后端进程号及恰好 1 条写入。真实消息通过 8 路独立连接重复登记，均取得同一答复和一组事件。32 路订单、同票和异票各 32 路付款通过。另运行三轮各 32 用户，核对各自 3 次询价确认和 2 份独立执行回执。

平台在结论及执行回执落库后强退，重启返回相同字节。商户写入前、同步后、上报前、收到确认前强退，按是否已持久化检查重试或补报。未模拟整机掉电。
