# 可信采集与重建验收记录

## 本轮复现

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
