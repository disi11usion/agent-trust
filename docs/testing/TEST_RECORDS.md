# 验收记录

这里保留每轮改动的实测结果，新的在前。除特别说明外，都在本机使用独立测试库 `agent_trust_test` 和本地模拟执行方，没有真实付款或模型调用。怎样选择和运行测试，见[测试策略](TEST_STRATEGY.md)。

各轮都会提示 Flyway 未验证 PostgreSQL 19，以及 Vite 有产物超过 500 kB，下文不再重复。表中空格表示当时没有记录。

|轮次|主题|Java|Rust|Bun|Vitest|Chrome|
|---|---|---:|---:|---:|---:|---:|
|[EVID-93](#evid-93--采购证据演示)|采购证据演示|86|17|16|49|33|
|[EVID-88 至 92](#evid-88-至-92--可信重建)|可信重建|86|15|16|48|27|
|[UI-87](#ui-87--摘要与字段来源)|摘要与字段来源|84|15|16|47|27|
|[EVID-86](#evid-86--教学案例与真实追溯分开)|教学与真实追溯分开|84||16|44|27|
|[EVID-85](#evid-85--授权执行与对账状态)|状态含义|83||16|45||
|[EVID-84](#evid-84--契约版本切换)|契约版本切换|82|||||
|[EVID-83](#evid-83--公钥退役)|公钥退役|81|||||
|[EVID-82](#evid-82--核验失败与暂时不可用)|核验失败与不可用|80||16|43|4 项专项|
|[EVID-81](#evid-81--链头验签)|链头验签|62|||||
|[EVID-80](#evid-80--调用链工作台)|调用链工作台|71|14|16|42|25|
|[EVID-79](#evid-79--转交与历史追溯)|转交与历史追溯|71|12|16|32|23|
|[EVID-78](#evid-78--业务端演示首页)|演示首页|||||21|
|[EVID-77](#evid-77--双站)|双站|54|12|16|12|18|
|[EVID-76](#evid-76--签名与隔离)|签名与隔离|||||12|

## EVID-93 · 采购证据演示

按 [ADR 0072](../adr/0072-purchase-evidence-demos.md) 验证三个新增选项。沿用 13 个身份、原契约和协议 60。

- 执行 `./mvnw spotless:apply` 后，最终 `./scripts/check.sh full` 通过。Java 86 项无失败、错误或跳过，Rust 17 项、Bun 16 项、Vitest 49 项、部署脚本 33 项、启动器 7 项通过。32 路同票付款仅一份订单和一笔付款。
- `python3 -B -m scripts.integration.scenarios60` 的 19 个场景和多版授权通过。`python3 -B -m scripts.integration.choices` 的 153 组签名流程通过，其中重复派单 4 组、收到低价却没用 8 组、有结果没确认 6 组。比价逐项核对转交、签收与使用。重复派单从成交回执和被拒结论分别核对调用签名方，未确认场景同时核对主路径和授权范围。
- `python3 -B -m scripts.integration.browser` 通过 33 项 Chrome 测试。新增 6 项覆盖 1440 和 390 像素，分别从业务端打开成交回执、被拒结论、比价输入和未确认的旁支。手机上的“查看调用链”整段换行。
- 另在隔离栈中仅让比价智能体的 `/v1/evidence/inputs` 返回一次 HTTP 503。报告中签收为 `UNKNOWN`，比价、接单和用户确认后的模拟付款仍完成。
- 反向验证在独立的编排方副本中进行。改成每份申请一确认就委派，未加延迟时 4 次都恰好得到预期结论。再把第二份确认推迟 400 毫秒，4 次均为一份 `INCOMPLETE`、一份 `VERIFIED`，重复派单断言均失败。正式实现等待两份确认，回归另核对第二次确认早于首次委派。
- 本机 Rootless Podman 6.2.1 执行 `python3 -B deploy/local.py start --built`，运行包校验和两份 SHA-256 校验通过。用演练脚本的 HTTPS 客户端提交一笔两家、500 元的重复派单。询价 B 成交，询价 A 因次数用完被拒。两个登记签名方与各自的一级委派链一致，确认付款后接单和收款回执各一份。商户重启并重放台账后通过查询复验。演练栈和虚拟机已停止。
- 沙箱内 Bun 监听临时 Unix 套接字返回 `EPERM`，在允许监听的环境单跑通过。首次 full 的 Prettier 检查发现 `options.ts` 需要格式化，修正后单项通过。

## EVID-88 至 92 · 可信重建

|本轮执行|本地结果|
|---|---|
|local-db.sh start，基线 clean verify，cargo build --release --locked|agent_trust_test，PostgreSQL 19.0，旧版 84 项通过，单独保留原版及首版规则 JAR|
|spotless:apply，clean verify|86 项，0 失败、错误和跳过。图组合在 1 个测试方法内完成|
|check.sh full|修正后通过。Rust 15 项、Bun 16 项、Vitest 48 项、部署脚本 33 项、本地启动器 7 项，含真实签名演练与 32 路同票付款|
|scenarios60，choices|19 个场景、多轮授权，135 组签名业务组合|
|settlement-scenarios.py core、stress、reconfirm|同票与异票并发、迟到回执、两次各 11 份不匹配回执拒绝、3 轮各 32 用户、强退恢复、确认过期及续签通过|
|unknown_task --browser --measure，transfer_integrity --browser|打印、公钥重建、敏感字段和缺失转交通过。12 个签名定位样本见[重建实验](../experiments/README.md)|
|late-browser，isolated_apps --browser，integration.browser|晚到回执、两站隔离、平台中断后清屏和 27 项 Chrome 验收通过|
|experiments.evidence --browser --measure|独立签名登记、输入边界、竞争名额、两类原件损坏、停机复验和 1440 / 390 像素工作台|
|integration.legacy_replay|分别使用保留的基线与规则升级前 JAR，在临时 schema 生成 47 条签名事件，切换到 V27 后以只读进程比对|

原件比较逐条核对事件 ID、哈希、链头、答复和三类原始消息摘要，并比较授权、结论、回执依据、因果图和字段图。60.1 是本轮的中间构建，没有作为正式版本发布。

过程中发现并修正：

- 第一次 full 在契约切换后发现，普通查询的执行资格时点会随时钟变化。没有适用申请时改为空，保留逐字段相等的断言。
- 初次浏览器专项读到了旧的 `dist`，重新构建后复验。
- 并发验收发现，右分支采用左侧数据时，两条委派路径曾被合并显示。改为按执行票据分别核对，手写图也增加了先后顺序检查。

V25 保护测试按预期拒绝了非空旧表并回滚。

## UI-87 · 摘要与字段来源

- 在 1440 和 390 像素下，从收款回执选择金额、商户、收款方和币种。摘要自动打开并滚动回顶部，完整依赖链接和清除高亮可用。排期的开始时间有并列来源，计算说明只在存在计算输入时显示。
- 从回执查看签名结论和其他事件，编号、标题和当前起点正确。智能体列表、详情和手机抽屉中的询价、比价图标一致。页面单测另外覆盖敏感字段、转交缺口、13 个已知身份和未知身份。
- `check.sh full` 通过，启动器 7 项、部署检查 33 项。32 路同票付款只产生一份订单和一笔付款。
- 最终构建通过 27 项 Chrome 测试。`scenarios60` 通过 19 个场景和多版授权。`late-browser` 确认撤销后补报的回执、原执行依据与冲突告警都可以核对。

## EVID-86 · 教学案例与真实追溯分开

`check.sh full` 和最终的 `clean verify` 通过。移除了已删除业务判断模块的测试，加强了真实订单断言。19 个场景、多版授权、135 种签名组合和核心结算全部通过，未知打印、跨进程复验、补报、撤销与应用中断也通过。

Chrome 复查了桌面和 390 像素下的订单及历史授权。错选示例中，459 元显示为已引用；漏用示例中显示为未引用；较晚时段显示为签名选择。

过程中发现并修正：

- 普通资源读取曾被误标为锚点读取，已按异常类型修正。V25 对比加入新投影的独立预期，仍对照全部旧字段。
- 压力初测第 2 轮出现询价确认数不符。原因是 `RESULT_UNKNOWN` 后重试，个别任务有 5 次确认。按 [ADR 0070](../adr/0070-evidence-only-workspace.md) 衔接模拟询价超时后重建 Rust release，原断言连续通过 3 套 stress。3 套合计 9 轮各 32 用户，每人三次询价确认和两笔签名执行，每套都包括平台与商户故障恢复。持久化同步、付款、并发量和断言都没有改动。
- 额外的 clean 命令首次遇到 zsh 括号解析错误，改在 `backend` 单独执行后通过。

V23、V25、旧版转交缺口和当时的 V26 都经独立进程复验，契约移出配置后再退役公钥的联合验证也通过。单机结果不能保证其他负载下没有超时。本轮没有做生产升级、双主机 TLS 演练或远端 CI 验收。

## EVID-85 · 授权、执行与对账状态

- `scripts.integration.reconciliation` 连接真实平台和本机模拟执行方，核对空台账、无配置、停机和错误身份。
- Chrome 验证了 apps、workspace、authorization、cases、late-browser、未知任务和旧版转交缺口，包括 390 像素下的对账。
- 旧版转交专项确认，历史可信与当前不完整可以并存。升级专项完成 V23 → V26 → V23 只读 → V26 公钥复验。
- 首次回归发现，后来的撤销会改变旧回执的时间标签，修复后原逐行断言通过。
- 自然过期使用确定性的时间边界测试，没有等待一小时。之后运行 `reconfirm`，等待实际的 60 秒凭证过期，确认再次确认只关联新凭证。

## EVID-84 · 契约版本切换

`python3 -B -m scripts.integration.contract_switch` 覆盖以下情况，切回后跨进程逐份比对报告：

- 同一身份的整数契约与文本契约并存
- 拒绝旧清单，新授权绑定新契约
- 旧票据拒绝错误类型并正常收尾

没有引入热更新。

## EVID-83 · 公钥退役

`key_retirement` 用 `96e8718` 的 V25 JAR 写入旧采购，升级到 V26 后轮换查询方、退役商户，再只读重启并比对三份报告。覆盖十个签名域的缓存、边界相等时拒绝、清单缺失和八种 HTTP 写入。

授权批量写入仍为 4 条 SQL，13 条清单原件的映射与回滚通过。`EXPLAIN ANALYZE` 读取 13 行，由 `task_contracts_pkey` 位图扫描与 `agent_contracts` 哈希连接，单次 0.060 ms。没有执行更早的 V23 专项。

## EVID-82 · 核验失败与暂时不可用

真实的查询取消、超时、事务回滚和两类锚点错误都通过，另用事务异常注入验证了传播。在隔离栈删除根事件的客户端签名后，查询返回 `MISSING` 和事件 1。503 和 422 两种情况都没有付款。

本机已有 Vite 占用开发锁，独立栈改用构建产物，apps 与 workspace 的 4 项 Chrome 测试通过，包含 1440 和 390 像素。

## EVID-81 · 链头验签

两个测试类共 7 项通过，无跳过。

- `VerifiedHeadsTest` 核对三项完整匹配、失败不缓存、按最近访问淘汰、公钥表实例隔离，以及验签期间其他线程仍可查询。
- `VerifiedHeadsDatabaseTest` 在回滚事务中加载根事件，追加请求后再加载两次。实际验签 2 次，锚点检查 3 次。逐一改动首条事件的内容、签名或公钥编号，都返回 `UNTRUSTED_EVIDENCE`，恢复原值后能重新加载。同步改写末条事件内容、事件摘要、历史摘要和任务头后，两次读取都重新验签并拒绝。
- 做了反向检查。忽略缓存键中的签名时，两个测试类各失败 1 项。回放改为直接调用 `verify` 时，实测验签 5 次，次数断言失败。还原后 7 项再次通过。

`check.sh full` 中 Java 62 项通过。之后串行运行 `scenarios60` 和 `settlement-scenarios.py crashes`，14 个采购和 5 个排期场景、多版授权、离线只读复验，以及平台两处和商户四处强退恢复都通过。

## EVID-80 · 调用链工作台

- `check.sh full` 通过，启动器 7 项、部署静态测试 33 项，双站构建和产物隔离检查通过。
- 业务端 31842 与追溯台 31843 的 25 项 Chrome 测试通过，授权 v1 和 v2 的归属与连线按报告的事件 ID 判断。测试覆盖回执与确认、历史跳转、手机操作、虚线后继、单独展开执行段和慢响应乱序。
- 新增专项首次运行时发现，旧样式覆盖了虚线间距，统一后通过。复看手机截图时发现起点下缘被裁切，调整简略图层间距后，再跑工作台与原地切换 3 项，全部通过。同时增加断言，要求起点的上下边界都在画布可视区域内。
- 用临时 schema 串行运行五项浏览器专项，全部通过：未知打印、迟到回执、缺失转交的新旧版本，以及真实 JVM 中断。旧版使用本地保留的 `0bd90d1` JAR。

## EVID-79 · 转交与历史追溯

基线是 `0bd90d1`，设计见 [ADR 0063](../adr/0063-transfer-integrity-and-historical-projection.md)。表中的事件序号来自某一次运行，并发询价的编号可能不同，测试按事件 ID 和真实绑定断言。

### 修复前后

|检查|基线复现|新版本实测|
|---|---|---|
|独立 QUOTE → ORDER，2 / 缺失 / 2|只读与签发均为 TRUSTED，原因 VERIFIED。lineage 为 VERIFIED / MISSING / UNRESOLVED，字段边界已报 MISSING_TRANSFER，主路径无缺口|只读与签发均为 INCOMPLETE，原因 INCOMPLETE。lineage 保持，主路径和边界各一处 MISSING_TRANSFER，首次偏移为空，无回执，不可再次确认|
|展开其他授权|真实 groups 函数把 grant2 的 owner 设为 grant1，第三版也归第一版|简略和详细模式保留各自授权节点。Chrome 双轮实测授权 #3 和 #51 分开，#51 连到第二轮首个结果 #55。两轮都向 A 支付 486 元，第二轮收款 #94 的运行凭证、签名结论和回执正确相连|
|旧回执中的未引用|历史夹具中 v1 的 b1 在 v2 形成后从默认图消失。只按动作选取又会误收 other1|同一旧链接在新授权前后、刷新及展开旁支后均见 B 家 459 元（本次 #18），它没有被提供给比价，未加入祖先。打印专项中 #6 被 #12 实际使用，对 #20 则为 UNUSED|

### 复现方法

1. 新签发的场景运行 `python3 -B -m scripts.integration.transfer_integrity --browser`，不需要基线 JAR。
2. 历史场景先在改动生产代码前保存基线 JAR，再运行 `python3 -B -m scripts.integration.transfer_integrity .local/e79/base.jar --browser`。不要用修复后的 JAR 充当旧版本。
3. 脚本先在临时 schema 用旧 JAR 签发 `TRUSTED`，由模拟执行方提交真实签名回执。随后停止智能体，改用新 JAR、公钥和只读连接，逐项比较事件与摘要、原始结论绑定、授权历史、字段图及偏移分析。只有新报告补出主路径缺口。
4. 在独立测试栈运行 `(cd apps && STACK_UI_PORT=31842 bun run test:e2e external/history.spec.ts)`，检查旧回执、真实边端点和选中项。`external/refocus.spec.ts` 会延迟一次响应，检查画布没有卸载、页面没有回到顶部、迟到响应不会覆盖新起点，以及复验失败后旧证据清屏。

### 结果

|命令组|结果|
|---|---|
|backend 的 `./mvnw spotless:apply`、`./mvnw verify`|71 项通过，失败、错误、跳过均为 0。含 16 项 TransferIntegrityTest，走真实 Review、Evaluation、反向追溯和 DriftEvidence 比较路径|
|apps 的冻结安装、check、test、build|Bun 16 项、Vitest 32 项，双站构建与产物隔离检查通过|
|`./scripts/check.sh full`|Rust 12 项、启动器 7 项、部署静态测试 33 项。覆盖真实签名、未知契约、故障拒付、跨进程只读复验、篡改拒绝和并发结算。转交专项加入 backend 组|
|`scenarios60`、结算 core / stress / reconfirm|14 项采购、5 项会议、多轮授权通过。32 路同票及异票、三轮各 32 用户、进程中断恢复、迟到回执、自然到期后再次确认通过。两次确认中仅第二张票据被使用|
|浏览器|首次 22 项 Chrome 通过。改为点击节点直接换起点后，追加验收 23 项通过。另跑未知打印、迟到回执、转交缺失的新旧 JAR 四项浏览器专项，均通过。覆盖 1440、390 像素、键盘、链接刷新、详情选中、显式切换、授权和凭证连线|

过程中遇到的环境问题：

- 沙箱内 Bun 监听本地套接字返回 EPERM，换到允许本地监听的环境后通过。
- 原测试栈占用了默认目录和 Vite 命令锁，专项直接启动失败。改用临时启动包装，为 Vite 设置独立的 cacheDir，配合临时状态目录、临时 schema 和 31860 端口段。原测试栈和 PostgreSQL 保持运行。
- 一次运行中本机时钟跨越数小时，出现 Chrome 超时、`MANIFEST_EXPIRED` 和迟到回执快照断言失败。用新任务串行复跑通过，没有放宽签名时限。
- 新增用例首次在交接完成前就记录了地址，已改为等图可见。最后一次文案改动触发了 Prettier 换行检查，已修正。

## EVID-78 · 业务端演示首页

`check.sh full` 和 `(cd apps && STACK_UI_PORT=5173 bun run test:e2e)` 通过。`apps/external/home.spec.ts` 检查三种比价示例、键盘和焦点、旧链接预填、修改需求、跳转目录，以及漏用低价的真实模拟结果。首页切换示例时没有 POST 请求。320、390、540、744、820、1024 和 1440 像素宽度下都没有横向溢出。

## EVID-77 · 双站

本机 macOS arm64。项目集群和 Podman 独立测试卷都使用 `agent_trust_test`。这里只记录本地结果，上线过程见[发布记录](../deployment/RELEASES.md)。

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

双主机演练按[部署说明](../deployment/DEPLOYMENT.md#本机演练)在新目录准备测试身份，依次核对发布包解包和 SHA256SUMS，再运行 `evidence-edge-test.py`，以及 `rehearse.py` 的 https、faults、rollback 和 backup。

- 打包页面的 `check-demo.mjs` 通过。localhost 和 trace.localhost 的 Cookie 各有自己的主机与路径，互访接口返回 404。
- 18 个容器的挂载、网络与故障恢复通过。坏包回退时，17 个非数据库服务重建两次。
- 五份加密归档还原后，记录数、签名数和执行回执数分别为 614、614 和 23。

过程中发现并修正：

- 首次浏览器回归发现，虚线后继没有标出当前选中的详情。修复后先单跑失败用例，再全跑。
- 首次 HTTPS 演练发现交接页响应头重复，Caddy 改为最后覆盖。
- 旧包因控制文件摘要不一致被回退演练拒绝，重新打包后通过。

移除了旧首页、案例播放和石墨主题的专属断言，保留真实付款、回执和旁支核对。本机检查不包含生产 DNS、证书、线上主机或远程 CI。

## EVID-76 · 签名与隔离

2026-12-25，macOS arm64。只有专项脚本生成的临时 schema 会被回收。编号对应 [ADR 0061](../adr/0061-app-split.md) 的设计要求。

|设计项|覆盖和复现方式|
|---|---|
|1|isolated_apps.py 和 client_messages.py 用独立 OpenSSL 公钥核对数据库信封。renew.py 实际等待声明凭证到期，再独立验证第五类原件|
|2|client_messages.py 检查双向身份冒用、停用密钥、签名域不符、过期及未知字段与拒收计数。把现用公钥移入 retired 再重启，可查旧历史且拒绝再次写入。RegistryTest 拒绝公钥重合|
|3|scenarios60.py 的旧声明返回 409。isolated_apps.py 替换申请摘要、撤销版本时核对事件数不变|
|4|client_messages.py 从 8 个线程提交同一报文，响应逐字节相等，仅有一个事件。换原文或抢占已存在任务号返回 409|
|5|临时 schema 内修改、两两互换、删除原件，查询均返回 422，恢复后重读通过|
|6|upgrade.py 在 V23 真实建单和付款，升级后原授权标为 PLATFORM_RECORDED，撤销标为 CLIENT_SIGNED。ClientAuditTest 验证禁止反向降级|
|7|四声明三版授权的第一条撤销为 SUPERSEDED，指向下一条确认摘要。显式撤销为 CLIENT_SIGNED|
|8|在临时 schema 回退 V23 只读查看新任务，再以 V25 仅公钥 JVM 复验新旧链头。独立打印和采购另核对完整报告|
|9|两令牌各自可查，POST 查询返回 405，无签名消息被拒。另一浏览器的任务查询返回 404|
|10|local_stack_test.py 检查应用环境。Podman topology 核对挂载和网络成员，向本项目数据库容器 IP 的 5432 端口实际连接均失败，追溯台也无法连接编排入口|
|11|isolated_apps.py 将运行交给编排后强退业务端。追溯台读到订单已执行、付款等待确认。重启业务端确认后可从收款回执反查|
|12|isolated_apps.py --browser 在两个页面都已显示执行回执后停掉真实 JVM，Chrome 验证不可用提示及旧结论清屏|
|13|Bun 测试覆盖非 GET 拒绝、只接受查看凭据和不发 Cookie。Chrome 检查 Cookie 路径、跨应用导航、业务端 422 和两端 503。fault_check.py 使历史读取 SQL 失败或原件缺失，商户均不付款，台账逐字节不变|
|14|full 保留 19 个场景、未知打印、真实并发、对账、字段图、偏移及授权历史。另跑 stress、reconfirm、打印与迟到回执 Chrome 专项和 12 个真实页面用例|
