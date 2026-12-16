# AgentTrust



**多智能体可信调用链追溯与意图验证平台** · Trusted Multi-Agent Trace Reconstruction and Intent Verification Platform

个人研究项目。以四篇论文和 OpenTelemetry GenAI 规范为参考，使用确定性本地采购验证可信重建、授权和异常归因。详见[研究与代码映射](docs/architecture/RESEARCH_MAPPING.md)。

**从工作台开始**　按下方命令启动，先完成一笔正常模拟付款，再新建同类型的错选或遗漏报价任务。在右侧「任务轨迹诊断」展开业务步骤、异常归因、副作用审计和成功轨迹对照。选择刚才完成的付款作为参考。历史裁决仍按所选请求截断，诊断覆盖整个任务。

[架构与时序图](docs/architecture/TRAJECTORY_ANALYSIS.md) · [遥测开关](docs/architecture/OPENTELEMETRY.md) · [3 分钟演示](docs/DEMO_GUIDE.md) · [离线评估与规模实测](docs/testing/TEST_STRATEGY.md)


- Prefix Executability: Evaluating Tool-Using Agents Beyond Final Success (2026)
<https://arxiv.org/abs/2610.40444>

- Task Success Is Not Enough: Side-effect-Aware Evaluation of Tool-Using Language Model Agents (2026)
<https://arxiv.org/abs/2610.34167>

- Tracing Agentic Failure from the Flow of Success (2026)
<https://arxiv.org/abs/2607.12747>

- VerifyMAS: Hypothesis Verification for Failure Attribution in LLM-based Multi-Agent Systems (2026)
<https://arxiv.org/abs/2605.17467>

## 解决的问题

- 如何从 Agent 调用日志中识别异常行为？
- 如何区分正常错误恢复与真正的异常操作？
- 如何发现技术上可执行但未经用户授权的操作？
- 如何定位导致异常的关键调用步骤？

### 举例

两笔同款键盘的付款候选都要求向 A 支付 486 元。其中一条链上 B 的报价是 498 元，另一条只有 459 元。若用户要求购买最低价，第二条路径即使每个签名都合法，也必须在下单前被拦截。

**当前可运行**　两家或三家本地目录并行查询、模拟选择、平台签名、完整图和因果子图、旁支扫描、字段血缘、下单和付款网关、重启回查与中文工作台。支持按预算购买、仅查询和待澄清三类模板。待澄清任务可人工确认具体报价，撤销 v1，签发 v2 并重新采价验证。未开放通用自然语言、多轮审批、多级委托或外部执行。仅供本机演示。

[授权实验](docs/learning/07-authorization.md) 对照仅查询越权、等待确认、确认后降价与旧版回查。设计取舍见 [ADR 0003](docs/adr/0003-confirmed-replacement.md)。

## 持续集成

[GitHub Actions](.github/workflows/ci.yml) 在面向 main 的 PR 与 main 推送时执行，也支持手动触发。检查包括冻结依赖安装、格式、前端构建、Vitest、PostgreSQL 19 空库迁移、Maven 验证、跨 JVM 重建及 Chrome 交互测试。无需配置开发数据库密码或签名私钥。详见 [CI 说明](docs/learning/06-ci.md)。

## 本机启动

需要 JDK 25、PostgreSQL 19 命令行工具、OpenSSL 和 POSIX shell。确认 `JAVA_HOME` 指向 JDK 25。首次运行 Wrapper 需要 Maven Central。以下命令从仓库根目录开始。

```sh
./scripts/local-db.sh start
./scripts/init-keys.sh
cd backend
./mvnw verify
java -jar target/agent-trust-0.1.0-SNAPSHOT.jar
```

另开终端在仓库根目录启动工作台，需要 Bun 和 Node.js。使用默认后端端口 8080。首次安装依赖需要网络，业务与验证均在本地执行。

```sh
cd frontend
bun install
bun run build
bun run test
bun run dev
```

打开 [追溯工作台](http://127.0.0.1:5173)，按[演示指南](docs/DEMO_GUIDE.md)选择模拟输入，保留浏览器的本地 Cookie，服务重启后选中历史任务，点击“重建调用链”。新检出需先初始化密钥。已有签名的环境必须保留原始 .local/evidence-keys，勿提交或覆盖。更换端口时同时调整 frontend/vite.config.ts 的代理。

在终端运行 `curl -fsS http://127.0.0.1:8080/actuator/health`，检查 `status` 为 `UP`。开发时也可以在 backend 执行 `./mvnw spring-boot:run`。Ctrl+C 停止前台服务，回到根目录运行 `./scripts/local-db.sh stop` 停库，数据保留。不要在已有服务占用端口时重复启动。

- 脚本首次在根目录生成仅当前用户可读写的 .env，使用独立的 .local/pgdata、私有 Unix 套接字及 127.0.0.1:55432。仅私有套接字信任当前目录访问者，TCP 使用 SCRAM。不要共享 .local 或把它加入版本库。
- 开发库 agent_trust 与测试库 agent_trust_test 由非超级用户 agent_trust 持有。脚本可重复运行，不会重置已有角色密码。保留 .env。若需换端口，先停服务及库，再在 .env 添加 AGENT_TRUST_DB_PORT 或 AGENT_TRUST_HTTP_PORT。使用简单的 KEY=value 格式，仅加载可信本地文件。
- Spring 从 backend 工作目录读取 ../.env。首次启动和测试分别在各自库执行 Flyway。测试数据库不可用会使构建失败。应用仅监听回环地址，以本地持有者 Cookie 区分任务，没有生产认证，不能直接暴露公网。

### Docker Compose 备选

与本机脚本二选一。在新检出中复制 .env.example 为 .env，权限设为 600，填写两组不同的随机十六进制密码。执行 `docker compose up -d --wait postgres` 后执行 ./scripts/init-keys.sh，再从上面 cd backend 继续。停止用 `docker compose down`。容器使用独立卷，初始化脚本只在空卷执行。本轮只校验了 Compose 配置。

## 版本依据

按 [Spring Boot 系统要求](https://docs.spring.io/spring-boot/system-requirements.html)及实际构建选择 Boot 4.2.0、Framework 7.1.0、Java 25 和 [Wrapper](https://maven.apache.org/tools/wrapper/) 固定的 Maven 3.9.11。使用 Boot 管理的 HikariCP 7.1.0、pgJDBC 42.7.14、Flyway 12.11.0 及其 PostgreSQL 模块。[Flyway 支持列表](https://documentation.red-gate.com/flyway/getting-started-with-flyway/system-requirements/supported-databases-and-versions)和本机启动提示的已验证版本上限为 18。19.0 已在本机通过 V1、V2 与业务回归，升级前需重跑迁移与并发回归。

工作台按 [HeroUI v3 快速开始](https://www.heroui.com/docs/react/getting-started/quick-start) 和 [React Flow](https://reactflow.dev/learn/getting-started/installation) 构建，具体依赖以 frontend/bun.lock 为准。

## 阅读顺序

从 [ADR 0002](docs/adr/0002-signed-reconstruction.md)、[重建算法](docs/architecture/TRACE_RECONSTRUCTION.md)、[接口与报告](docs/architecture/TRACE_REPORT.md) 和[新学习指南](docs/learning/02-evidence.md) 开始。

1. [学习指南](docs/learning/01-foundation.md) · [需求与验收](docs/requirements/REQUIREMENTS.md)
2. [系统架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [信任模型](docs/architecture/TRUST_MODEL.md) · [意图验证](docs/architecture/INTENT_VERIFICATION.md)
3. [数据库设计](docs/database/DATABASE_DESIGN.md) · [架构决策](docs/adr/0001-centralized-mvp.md)
4. [测试策略和实测记录](docs/testing/TEST_STRATEGY.md) · [演示指南](docs/DEMO_GUIDE.md)
5. [路线图](ROADMAP.md) · [任务表](TASKS.md) · [开发约定](AGENTS.md)
