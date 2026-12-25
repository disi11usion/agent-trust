# 可信采集与重建任务

## EVID-76 · 两轮审查收尾

|问题|改动|本地提交|
|---|---|---|
|静态资源缓存|Hono 只长期缓存已存在的构建资源，Caddy 透传页面策略，接口保持禁止存储|c541f04|
|部署文档|按模板计算宿主 17 个 Pod、32 个内部网络，演练 18 个 Pod、35 个网络|2f64270|
|旧静态发布|移除站点复制及安装依赖，保留套接字目录权限检查和回退|d1338ab|
|入口名称|字段链接直接指向追溯台，保留旧链接跳转|d4a3973|
|多版结果|原文、回执和演示判断使用同一版授权|06afe3e|
|凭证转交|保留失败提示，当前页面可重试原始字节，过期后停止重试|caee3ad|
|发布健康检查|两端均须实际读到平台登记列表，增加失败回退测试|8e112a0|
|查询令牌|一个槽位损坏时另一个有效令牌仍能查询|4fe5540|
|本地身份|记录已初始化状态，阻止不完整恢复后重建签名身份|5a8f32e|
|旧会话|从 V23 升级后用原浏览器会话打开旧执行报告|32eb172|

完整回归、15 项真实栈 Chrome、旧会话升级、容器缓存与故障演练、坏包回退、加密恢复和打包页面验收均通过。未推送，未对外部署。另将本地工具目录 .superpowers/ 加入忽略规则（bb77cf3）。[收尾决定](docs/adr/0061-app-split.md) · [回归记录](docs/testing/TEST_STRATEGY.md)

## EVID-76 · 三应用拆分

步骤 1 至 7 已在本地实现，14 项验收见[测试策略](docs/testing/TEST_STRATEGY.md)。未发布到远端。

|步骤|内容|本地提交|
|---|---|---|
|1|故障分类，数据库和锚点不可读返回 503|00529d8|
|2|Bun 工作区、跨语言签名和所有者样例|f6dd3ef|
|3|客户端消息、V24、幂等、复验和授权报告|9792fcd|
|4|业务端签名和凭证转交，提前开放令牌查询|a284b96|
|5|移除平台会话和无签名写入，补齐隔离检查|6e98ecc|
|6|[业务端原型](docs/prototypes/business.html)、[追溯台原型](docs/prototypes/trace.html)、两个独立应用，移除旧前端目录|48d61a4|
|7|隔离网络与发布包、升级、回退、备份恢复和内存实测|本次提交 EVID-76.7|

Java 53 项、Rust 11 项、Bun 11 项、Vitest 7 项、启动器 5 项、部署 28 项和常规 Chrome 12 项均通过。另跑独立打印、迟到回执、真实 JVM 停机清屏、自然到期、三轮 32 用户与六处强退。真实 JAR 升级再回退只读复验通过。18 个 Pod 演练中坏包回退、断网恢复、加密恢复均通过，复原 563 条签名事件，其中 19 张执行回执。详见 [ADR 0061](docs/adr/0061-app-split.md)、[部署说明](docs/deployment/DEMO.md)和[学习资料 46](docs/learning/46-client-evidence.md)。

## EVID-75 · 测试精简和日常快速检查

删除重复场景、参数矩阵和页面回放，六组框架用例由 248 项减至 114 项。默认 `./scripts/check.sh` 共用一次真实模拟栈，提交前执行 `./scripts/check.sh full`，保留 19 个协议场景。CI 后端入口继续运行完整后端组。实测默认检查从 81.08 秒降到 14.99 秒，full 用时 68.79 秒。压力恢复与 10 项 Chrome 用例通过。并发与恢复专项可在 full 后单独补跑 stress。[测试策略与取舍](docs/testing/TEST_STRATEGY.md) · [ADR 0060](docs/adr/0060-test-scope.md)

## EVID-74 · 后端分包与 PostgreSQL 访问规范化

已将原 remote 中的采集、协议、身份、自描述与追溯职责分开，统一由 Service 管理事务。五个 Repository 封装 JdbcClient，18 条独立 SQL 按模块组织。批量处理契约快照、字段盐、调用参与方与锚点巡检。保留协议 60、所有者校验、签名与原件核验、行锁、重放、拒收和对账边界，未修改 Flyway 或 API。

合并重复测试配置，抽出字段图样本构造，保留升级和原始字节样例。Java 102 项、前端单测 30 项、Chrome 46 项、真实 PostgreSQL 日常检查、19 场景、完整结算及恢复、双确认、独立打印和迟到回执专项均通过。[ADR 0059](docs/adr/0059-jdbc-boundaries.md) · [执行计划](docs/database/DATABASE_DESIGN.md#本机实测) · [回归记录](docs/testing/TEST_STRATEGY.md) · [学习资料 45](docs/learning/45-postgres-reconstruction.md)

## EVID-73 / A6 · 首次可观察偏移与下游影响分析

已实现。事件和指定字段追溯使用同一份复验历史。按真实引用找到各支路最早的转交或结果差异，明确区分后续值传递、声明依赖与中断。工作台支持查看三值、定位签名事件、切换字段及查看关联申请。R8 用执行登记实际持有的运行凭证区分同一申请的多次确认。

本地 Maven 95 项、前端单元 30 项、日常检查、19 场景、双确认自然到期、未知打印与迟到回执专项通过。本轮按精简验收范围执行，未重复全部强退和压力测试。[ADR 0058](docs/adr/0058-observable-drift.md) · [验收记录](docs/testing/TEST_STRATEGY.md) · [学习资料 44](docs/learning/44-drift-analysis.md)

## EVID-72 / A5 · 多轮授权历史与执行时授权上下文

已实现并通过本地验收。复用协议 60 已签证据，在一份报告中区分用户请求、声明、授权版本、运行凭证、再次确认和执行依据。工作台支持按版只读查看历史、时间线定位和回到原执行点。迟到回执与冲突按原申请和票据归属。R6 支持失败码字段依赖，R7 修正重复声明导致的假缺口。

实测同一采购任务四份声明形成三版授权，五份回执在仅公钥复验后仍能逐一定位。Java 89 项、前端单元 28 项、常规 Chrome 43 项、独立打印与迟到回执 Chrome 专项、19 个场景及完整结算通过。未改变数据库、签名载荷、签发顺序或授权策略。未进入 A6，未部署。[ADR 0057](docs/adr/0057-historical-authorization-context.md) · [实测](docs/testing/TEST_STRATEGY.md) · [多轮演示与阅读路线](docs/learning/43-historical-authorization-context.md)

## EVID-71 / A4 · 完整递归字段级依赖追溯

已实现并通过本地验收。任务及事件报告共享 fieldGraph，工作台可从任意有来源记录的结果字段展开多分支、同结果 self、参数与工具见证，保留原执行点和节点链接。案例页复用同一份索引。R4 将多候选敏感传播与唯一性判断分开，再次确认使用相同脱敏规则。R5 保留计算声明主体并列出缺失的契约引用。

Java 77 项、前端单测 25 项、常规 Chrome 41 项及独立打印只读 Chrome 专项通过。19 场景、完整结算、跨进程复验及五类篡改回归通过。未修改协议 60、存储、签名或授权判定，未进入 A5。[ADR 0056](docs/adr/0056-recursive-field-dependencies.md) · [验收记录](docs/testing/TEST_STRATEGY.md) · [学习资料 42](docs/learning/42-recursive-field-dependencies.md)

## EVID-70 / A3 · 字段原始来源与传递一致性分离

已实现并通过本地验收。保留本跳 state，在 lineage 中补充 origin、provenance、expectedProvenance 和 transfer。历史复验保留已核验的字段依据，报告仅沿明确一致的复制与选择继承来源。转交偏移、缺失或值改变时不将预期证明赋给实际值。工作台支持从回执字段定位签名调用、工具回执所在结果及计算声明，保留追溯起点与执行依据入口。

Java 68、前端 23、Chrome 37 项通过。完整日常检查、19 场景、未知契约、脱敏、只读重启和完整结算专项通过。未修改协议、存储、授权或执行规则，不含 A4 多路递归。[ADR 0055](docs/adr/0055-field-provenance.md) · [实测](docs/testing/TEST_STRATEGY.md) · [学习资料 41](docs/learning/41-field-provenance.md)

## EVID-69 / A2 · 执行回执与实际签名结论的精确绑定

已实现并通过本地验收。ExecutionBindings 通过签名回执引用的完整信封摘要核对执行依据，写入和复验共用历史绑定规则。A1 追溯图逐层显示 EXECUTION_BASIS，工作台可在申请、结论和回执间跳转。区分本次回执和同申请其他尝试的回执，保留曾经可信但尚未收到回执的缺口，展开旁支不替换授权主路径。

Java 64、前端 19、Chrome 34 项通过。19 场景、独立打印、原件及绑定负例、仅公钥离线重建和完整结算专项通过。未修改协议、迁移和授权策略，未实施 A3，未部署。[ADR 0054](docs/adr/0054-execution-verdict-binding.md) · [实测](docs/testing/TEST_STRATEGY.md) · [学习资料 40](docs/learning/40-execution-verdict-binding.md)

## EVID-68 / A1 · 以关键执行点为中心的调用链反向追溯

已实现并通过本地验收。事件接口在完整历史复验后产生 backwardTrace，区分本次执行的真实引用、辅助核验和其他旁支。工作台支持从执行点、节点、完整事件或 UUID 进入，按同次调用折叠，保留原始证据定位。完整任务和案例继续可用。协议 60、数据库和授权规则不变。

19 场景、未知任务、五类篡改、只读重启、结算全专项、33 项 Chrome 验收通过。没有做 A2 精确结论展示、字段递归或多版评估改造，未远程部署。[ADR 0053](docs/adr/0053-backward-trace-reconstruction.md) · [实测与复现](docs/testing/TEST_STRATEGY.md) · [学习资料](docs/learning/39-backward-trace.md)

## EVID-67 · 按职责命名与清理旧测试

14 个 Java 类型去掉版本后缀，保留协议 60 的报文、签名域、契约与存储格式。移除两份旧查询计划脚本，合并结算样例、凭证测试与临时 schema 工具。日常检查和完整结算专项在开发机通过。[职责分工](docs/architecture/SYSTEM_ARCHITECTURE.md#边界) · [ADR 0052](docs/adr/0052-responsibility-names.md) · [实测](docs/testing/TEST_STRATEGY.md)

## UI-67 · 讲解页面与新工作台，已实现待验收

ADR 0051。案例页恢复分步讲解并增加排期案例，新增追溯规则和智能体两页，工作台默认中文并可切换原始字段。界面统一使用“证据链平台”和“调用链追溯结论”。实测见 [测试记录](docs/testing/TEST_STRATEGY.md)。部署路由已加入新页面，尚未部署。

## EVID-66 · 审查修复与精简，已在开发机复验

修复更换公钥后无法登记、撤销后无法重新授权、对账读取可能长时间占用请求三处问题。删除旧协议档案、无关测试、死代码和多余 import，拆分过长的评估与报告方法。[取舍](docs/adr/0050-review.md) · [验收](docs/testing/TEST_STRATEGY.md)。三轮 32 用户压测在 4 核容器中未通过，修改前同样失败。EVID-67 在开发机复验通过，容器内失败原因仍未确定。未部署，未在原开发库执行迁移。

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
