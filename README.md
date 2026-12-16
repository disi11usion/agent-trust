# AgentTrust — Trusted Multi-Agent Trace Reconstruction

**多智能体可信调用链采集与重建系统**

在付款申请处，只给一个事件 ID、合法访问主体、持久化证据和受信公钥，能否独立恢复用户确认的范围、每次调用收到的输入、最后采用的数据和未被采用的旁支？AgentTrust 用本地确定性采购演示这个问题。

**先看两笔 486 元的申请。** 用户要求在预算 500 元内购买最低价键盘。A 报价始终为 486 元。B 为 498 元时可以下单，B 为 459 元时仍选 A 就应拒绝。再让比价只看 A 和 C。签名全部有效，B 的报价却只留在完整前缀里。三个结果相同的候选，只有第一笔能进入付款。

[三分钟演示](docs/DEMO_GUIDE.md) · [系统架构](docs/architecture/SYSTEM_ARCHITECTURE.md) · [报告契约](docs/architecture/TRACE_REPORT.md) · [源码学习路线](docs/learning/README.md) · [实测](docs/testing/TEST_STRATEGY.md)

## 从调用到可复验的报告

1. **采集**　确认原文和授权后，TracedInvocations 保存委托、受理参数和引用。虚拟线程携带不可变上下文并行查本地目录，编排线程核对返回并写入成功、失败或恢复事件。每条记录带任务内序号。
2. **保护**　一个比价步骤有多个输入，父指针只能说明谁发起。Typed DAG 分开调用、授权、数据、决策、重试和重规划。事件摘要绑定内容和上游类型边。滚动摘要覆盖所有已记旁支。平台用 Ed25519 签发检查点。
3. **反查**　选择历史下单或付款申请，点击「重建调用链」。只读服务从 PostgreSQL 一致快照批量读节点、边，验证结构、两个摘要和签名。图按申请截断，从目标反向 BFS 得到祖先集合，差集为旁支。必要报价由已确认授权给出，区分未取得与已取得未采用。
4. **解释**　点击「金额 ¥486」，从原价 450、运费 40、优惠 4 沿事件 ID 核对每一跳。外部收款方演示同时展示锁定值、外部入口和实际变更申请。历史意图判断、当前授权、后续已签裁决与实际回执分列。执行仍重新加锁检查。
5. **复验**　运行 `python3 scripts/restart-test.py`，最后一个 JVM 只提供公钥，使用只读连接。签名只能证明平台见证的字节。未观察到的调用、恶意同进程代码、外部身份、整库回滚和未提交的崩溃现场超出[信任边界](docs/architecture/TRUST_MODEL.md)。

仅本机模拟，支持采购、仅查询和一次补充确认。无真实支付、模型或外部采集器依赖。旧版签名任务保持只读，新任务写 schema 2。V3 不补签旧历史。首次运行新版前保留原数据库、.env 和原始密钥。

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

## 工程与验收

Java 25、Spring Boot 4.2、MVC、JdbcClient、Flyway、PostgreSQL 19。React 19、HeroUI v3、React Flow、TanStack Query、Bun、Vite 和 Tailwind v4。遥测默认关闭，[开关与语义](docs/architecture/OPENTELEMETRY.md)。Flyway 对 PostgreSQL 19 仍有版本提示。

完成上面的构建后，在根目录继续运行下列命令，自动化业务验证只连接 agent_trust_test。

```sh
python3 scripts/restart-test.py
(cd frontend && bun run prettier --check src e2e && bun run test:e2e)
```

[任务](TASKS.md) · [路线](ROADMAP.md) · [开发约定](AGENTS.md) · [审查矩阵](docs/architecture/REVIEW.md) · [架构决策](docs/adr/0006-trace-first.md) · [需求](docs/requirements/REQUIREMENTS.md) · [数据库](docs/database/DATABASE_DESIGN.md) · [CI](.github/workflows/ci.yml) · [历史研究参考](docs/architecture/RESEARCH_MAPPING.md)
