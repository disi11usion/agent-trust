# 验证记录与测试策略

## 2026-12-15 · Day 0 实测

Apple Silicon arm64。PATH 的 JDK 25.0.2 和 JAVA_HOME 可用，macOS java_home 未发现注册 JDK。系统 Maven 3.10.2，Wrapper 3.9.11。Homebrew PostgreSQL 19.0。Node 24.12.0、Bun 1.4.5、Docker CLI 29.10.1、Compose 5.8.1。Docker daemon 套接字不可用，未启动 Docker Desktop。

|命令或检查|实测结果|
|---|---|
|在仓库根执行 ./scripts/local-db.sh start 两次|独立实例连接成功，重复执行未重建数据库|
|backend 下 ./mvnw package 和 java -jar target/agent-trust-0.1.0-SNAPSHOT.jar|打包成功，开发库空库应用 V1，启动成功|
|curl -fsS http://127.0.0.1:8080/actuator/health|status 为 UP，仅暴露 health 管理端点|
|psql 查询 flyway_schema_history 和表清单|V1 success 为真，8 张业务表和 1 张历史表|
|backend 下 ./mvnw verify|首次 7 项通过，新增台账约束后 12 项通过，失败、错误、跳过均 0，重启校验 V1 无待执行迁移|
|[递归查询](../database/trace-plan.sql)|合成链回查 15 行，事务回滚后测试任务数 0|
|AGENT_TRUST_ADMIN_PASSWORD=placeholder docker compose config --quiet|配置解析成功，容器运行待验证|

沙箱最初阻止 Maven 缓存写入、PostgreSQL 共享内存和回环访问，获准后重试成功。Flyway 12.11.0 提示 PostgreSQL 19 超出已验证上限 18。JDK 25 下 Maven Guice 的 Unsafe 和测试代理动态加载有警告，本轮未启用 Preview 或改变全局 JVM 配置。

[集成测试](../../backend/src/test/java/com/agenttrust/BackendIntegrationTest.java)使用随机 HTTP 端口、Spring 管理的 JdbcClient 和真实 agent_trust_test。包括迁移与表、健康、500 脱敏、404、跨任务父事件、重复序号、付款缺预算、涨价、降价、改商户、拒绝决策与重复付款约束。注入异常的路由只编译进测试。写入用例以事务回滚清理。SQL 夹具直接准备订单和决策，仅用于验证外键和唯一性。

## Day 0 制定的后续验收清单（最新进度见下文）

- **规则单测**　可控时钟和不可变输入覆盖正常购买、仅查询下单、预算超限、涨降价、商户、商品、币种、数量、角色权限不足、子委托越权、授权过期及撤销、证据缺失及混用、审批后变参、外部指令。逐项断言优先级、差额、首次偏移和关联事件。
- **服务集成**　覆盖非法状态转换、重复确认、授权历史、幂等重放与冲突、缺证据拒绝的持久性、成功路径中途故障整笔回滚。从另一事务读取已提交结果，禁止用测试外层回滚掩盖提交错误。
- **真实竞争**　独立测试配置把池从默认 10 提高至至少 32 并预留检查连接，检查数据库连接上限。32 个工作线程各自开启事务，记录 pg_backend_pid()，屏障就绪后同时进入同一个网关，设置超时并收集全部异常。断言 32 个不同连接、一次首次执行、31 次同回执、数据库一笔有效付款且无重复成功副作用。用可控栅栏分别验证撤销先提交、支付先提交和失败重试。
- **系统与界面**　复跑[十个场景](../requirements/REQUIREMENTS.md)，核对 HTTP、数据库、图、时间线、审批后重验与跳过节点。前端建成后运行 bun install、bun run build、bun run test，按需加 Playwright。Docker 可用后以 Testcontainers 或 CI 空库再验证迁移。

## 2026-12-16 · 原项目 PostgreSQL 19 最终回归

先在根目录执行 ./scripts/local-db.sh start 和 ./scripts/init-keys.sh。所有自动化业务测试仅连接 agent_trust_test，原生实例 55432。集成测试密钥为临时独立密钥。外部可见性、重启与并发用例需要实际提交，会在测试库留下随机主体的隔离历史，后续测试不依赖这些历史。

|执行位置和命令|实测结果|
|---|---|
|backend · ./mvnw verify|40 项通过，失败、错误、跳过均 0，含原始 12 项、密码学 2 项、追溯集成 21 项和规模 5 项|
|项目根 · python3 scripts/restart-test.py|首次启动执行付款，停进程后以同一临时密钥启动新 JVM。报告和图一致，27 事件、42 边。跨主体读返回 404|
|frontend · bun install、bun run build|安装、类型检查和生产构建通过。JS 主包约 542 kB，Vite 提示后续拆分|
|frontend · bun run test|Vitest 2 项通过，覆盖投影、旁支和同层布局|
|frontend · bun run test:e2e|本机 Chrome、Vite 5175 和测试后端 18081，Playwright 两条流程均通过。需先打 JAR 包，使用本地 Chrome|
|开发实例健康与迁移|Actuator UP，工作台代理正常，开发库 V1、V2 均 success|

并发用例把测试池上限设为 36。32 个工作线程先取得连接，查询 pg_backend_pid 后等待同一闸门。验证 32 个不同 PID、所有回执相同、恰好一次首次执行、31 次重放、数据库台账一笔。单独验证撤销先提交后拒绝、回滚无付款、拒绝已提交。尚未用双向屏障覆盖撤销和付款的所有交错顺序。

### 核心重建耗时

ReconstructionScaleTest 在测试事务中真实写入签名节点和边。每一档先运行一次，再记录一次。10 节点为不完整流程，完备性应为假。其余规模在完整两家采购上增加独立的委托和接受旁支，侧重考察宽图，不能代表深链。两条批量查询含 JDBC 映射。图阶段包含结构校验，旁支列为商户覆盖和比较检查，差集与 DTO 构造计入总数。单位均为毫秒。

|节点|边|查询数|读取|建图与遍历|摘要|验签|旁支检查|血缘|总计|
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
|10|12|2|2.779|0.109|0.478|8.436|0.032|0.024|11.914|
|50|76|2|6.631|0.291|0.788|21.967|0.089|0.057|29.891|
|100|151|2|10.127|0.377|0.758|42.080|0.203|0.075|53.838|
|500|751|2|12.428|1.175|2.709|203.241|0.228|0.093|220.140|
|1000|1501|2|9.595|2.167|4.927|411.780|0.262|0.138|429.162|

该计时从已知 taskId 和边界开始，到核心 TraceReport 构建结束。未含 HTTP、身份查询、决策核对、网关执行或锁等待。完整 review 还会查询归属、授权和原始决策，并核验后续已签事实。样本不足以报告 P50/P95。大图首要成本是逐事件验签。SQL 计划见[数据库设计](../database/DATABASE_DESIGN.md)。

### 排查与未覆盖项

首次编译发现同名枚举引用，已改显式导入。图异常测试最初用错误任务输入同时测环，任务隔离提前过滤了节点。已拆分为跨任务和同任务非法边两项断言。前端构建曾因泛型空响应失败，已修正。开发过程中本地 .env 更新导致数据库认证失败，曾用临时 55439 实例复查迁移与重启。经授权将项目角色密码同步至当前配置后，重新在原实例执行上述全部回归。

该阶段待补仅查询、待确认和重新授权、授权过期边界、多级委托、非法跨版本边专项、超限图、模拟进程崩溃恢复及完整旧库回滚检测。未接入外部模型、遥测和支付。默认测试不依赖 Docker。

## UI-004 工作台回归 · 2026-12-16

- 首次 Playwright 启动时项目数据库已停止。复查端口后执行 ./scripts/local-db.sh start 恢复原生实例。首次页面回归发现重建按钮与提示文字定位冲突、嵌套标题和窄屏工具栏布局问题，已修复。
- frontend 中执行 bun install、bun run build、bun run test、bun run test:e2e 和 bun run prettier --check src e2e。生产构建与格式检查通过，Vitest 2 项，Playwright 4 项通过。画布单独加载，主 JS 约 566 kB，仍有 Vite 分包提示。
- Chrome 桌面 1440×960 覆盖刷新重建、遗漏报价与偏移分别定位、视图切换、模拟付款、键盘和指南。390×844 模拟触屏覆盖预算校验、商户选择、撤销、历史抽屉与横向溢出检查。没有进行真机或完整无障碍审计。
- backend 执行 ./mvnw verify，40 项通过，失败、错误、跳过均 0。业务测试连接 agent_trust_test。本次未改后端和数据库结构。

## CI-001 · 2026-12-16

工作流见 [.github/workflows/ci.yml](../../.github/workflows/ci.yml)。本机复验顺序如下，先从仓库根目录启动项目库。浏览器测试依赖 verify 生成的 JAR。

```sh
./scripts/local-db.sh start
(cd frontend && bun install --frozen-lockfile && bun run prettier --check src e2e && bun run build && bun run test)
(cd backend && ./mvnw --batch-mode --no-transfer-progress verify)
python3 scripts/restart-test.py
(cd frontend && bun run test:e2e)
```

本机原生 PostgreSQL 19 上后端 40 项、前端 2 项和 Chrome 4 项全部通过。跨进程核对 27 个事件和 42 条边通过。Vite 提示主包约 566 kB。CI 在 Linux 上另建临时容器，运行结果按提交查看 GitHub Actions。

## INTENT-001、AUTH-001、VERIFY-001 · 2026-12-16

本轮复查上方 CI-001 的本机命令，后端用 ./mvnw verify。项目实例为 PostgreSQL 19.0，业务测试仅连接 agent_trust_test。沿用 V1、V2，无新增迁移。

|验收|最新本机结果|
|---|---|
|Maven Wrapper|58 项通过，0 失败、0 错误、0 跳过。含原 40 项与 [授权集成测试](../../backend/src/test/java/com/agenttrust/trace/AuthorizationIntegrationTest.java) 18 项，原 32 连接付款并发仍通过|
|授权与重验|S2 正常查询无执行申请，越权尝试空权限、无订单和台账。S9 待确认无订单，确认后新分支独立比价，旧报告仅当前授权状态改变。并发确认一次成功、一次 409，只有一张订单|
|反例|缺报价、遗漏、错选均优先拒绝。错主体、跨任务、错版本、错摘要、撤销、过期、改写意图或报价或裁决、跨版本边、旧付款及旧页面撤销均受限。重验时 B 降至 459 元仍拒绝，付款阶段降价也拒绝|
|python3 scripts/restart-test.py|普通购买的 27 事件、42 边一致。三个独立 JVM 分别保存待确认任务、提交审批、重建两版报告并模拟付款。重复审批 409|
|Bun 与 Chrome|安装、Prettier、构建通过。Vitest 3 项，Playwright 8 项通过。新增刷新恢复查询、越权、审批、历史回查、确认后降价和窄屏撤销|

沙箱内启动项目库、连接测试库、绑定回环端口受限，获准在沙箱外复跑通过。新增前端测试夹具曾缺少 Review 字段，修正后类型检查通过。首次 Chrome 回归 5/7，键盘测试在提交后操作了旧选择器，另一项在提交完成前刷新。改为等待授权摘要可用后重跑 7/7。追加窄屏撤销后曾有一次 ResizeObserver 通知警告，缩短画布待确认标签后最终 8/8 未复现。Flyway 仍提示已验证版本上限为 18，Vite 提示主包约 570 kB。

过期用例在测试事务内把授权时间调整到过去，分别检查数据库时钟、当前有效性及拒绝审批，调整时间也改变了签名快照对应的授权行。没有真实等待一小时或模拟锁等待恰好跨越到期点。尚未覆盖撤销与付款的双向竞争栅栏、多轮审批及崩溃恢复。本轮未运行远端 CI。
