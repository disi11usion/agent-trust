# AgentTrust 项目开发约定

与用户中文沟通，技术文档和界面用中文。代码、注释、命名和 Git 提交信息用英文。开始前先读取 README、TASKS 和涉及的设计，检查 git status。对照实际代码更新进度，说明不合理设计及替代方案。文档位置见 [docs/README.md](docs/README.md)。

## 工作顺序

- 以 TASKS.md 中可验证的小任务为单位，不为未来模块预建空目录。
- 目标是独立证据平台，核心是收集、签名、串链、重建、溯源和对账。授权与签名结论是辅助能力。
- 优先保证确定性 Mock 采购链、真实 PostgreSQL、执行网关、交互展示和自动化测试。按需引入 Spring AI、追踪和虚拟线程，不引入消息队列或跨机器部署。
- Java 平台保持模块化单体，独占数据库和平台密钥。只有平台接库和签发平台证据。平台只核验证据和授权，新增身份依靠公钥和契约接入，禁止在主代码引入场景分支。
- 按 docs/protocol/SELF_DESCRIPTION.md 维护 AgentTrust 自描述证据协议（v60）。入口智能体解析原文，声明事实及计划。独立编排智能体负责顺序、并行和重试。模拟商户与日历查询结论后，自行决定是否执行、记账与补报。
- 业务端和追溯台分别使用 Bun、Hono、TypeScript、Zod 和独立查询令牌，从独立来源的根路径提供页面。只有业务端持有客户端签名密钥，追溯台只读。平台不接触浏览器会话。只有追溯台的 /trace-api/session 接收交接表单，禁止记录只读摘要。遵守 docs/architecture/APPLICATIONS.md 和 ADR 0061、0062。
- 保留用户文件和未提交改动。不得读取其他项目的凭据、操作其他数据库、修改无关全局配置或提交密钥。每次 push 需有针对该次操作的明确授权，禁止强推。

## 工程边界

- Java 25、Spring Boot 4.2、Maven Wrapper、MVC、Validation、Actuator、PostgreSQL 19。按功能包组织模块化单体。Controller 只转换协议，Service 管事务，Repository 用 JdbcClient 命名参数、文本块和 Record 或 RowMapper。禁止拼接输入、JPA、Hibernate ORM、MyBatis 和 Spring Data JDBC Repository。
- 生产 SQL 与 JDBC 映射只放在 `com.agenttrust.persistence` 下的 `@Repository`。复杂语句放 `backend/src/main/resources/sql/<模块>/<名称>.sql`，通过 `Sql.load` 以代码常量加载。只缓存 SQL 文本，按名称绑定全部外部值。单值可直接映射，复合行使用 Record 或 RowMapper，显式选择列，保留可空类型。数据库行进入报告前必须经过 Service 复验。
- Service 管理事务。客户端先取消息事务咨询锁，再锁任务。智能体任务写入先锁任务，同一事务完成事件、附表和链头更新。只读历史使用 REPEATABLE_READ，离开事务再生成报告和发起对账请求。批量读取按任务分组并保持事件顺序，避免按代理、字段和任务循环查库。新增复杂 SQL 需用 agent_trust_test 验证映射、回滚、查询次数与执行计划。调整包或类名后串行运行 `./mvnw clean verify` 和使用该 JAR 的跨进程测试。
- Flyway 版本迁移只追加，禁止修改已应用脚本。主键、组合外键、唯一约束和 CHECK 保护数据。金额以最小单位存 BIGINT，时间用 timestamptz。复杂查询给出索引理由和真实执行计划。
- 前端开始前核对 HeroUI v3 官方文档，使用 React 19、TypeScript、Vite、Bun、Tailwind v4、@xyflow/react、TanStack Query、React Router 和 Lucide。中文桌面控制台必须展示后端真实结果。
- 所有智能体（包括编排方）、LLM、工具和外部文本均不可信。先验原始载荷字节的签名再解析，等待网络时不得持有数据库事务、行锁或连接。默认本地 Mock。真实模型用结构化 DTO、超时、业务校验与降级，独立存储分析，不能授予权限或覆盖硬拒绝。严禁在数据库事务内等待模型。
- 代码结构规范工整，在关键函数、代码和文件上合理加入注释。代码文件最好不超过 200 行，保证可读性。

## 项目设计技能

技能文件只保存在本机的 `.agents/skills`，已加入 .gitignore，不提交到 GitHub。目录不存在时跳过对应技能，不影响构建和测试。

- 工作台布局、交互与视觉评审使用 `design-taste-frontend` 的 dashboard 工作流，配合 `heroui-react`。优先中文可读性、键盘操作、移动端复验和已有业务流程。
- 调用链、架构图和数据流使用 `diagram-design` 的分层、汇合与连线规则。交互图保留 React Flow，运行前示意须明确标识，实际证据以 TraceReport 为准。文档已有 Mermaid 保持可编辑。
- `hallmark` 用于新界面主题参考或用户点名的视觉评审。两站共用蓝白浅色主题，颜色与字体统一维护在 apps/shared/src/tokens.css。改动后检查桌面与 390 像素下的授权状态、异常和旁支辨识度。
- 技能仅在本项目使用。图片、字体和工具默认本地处理。禁止把真实证据、Cookie、密钥或内部数据发送到外部服务。

## 验收与交接

已有项目测试集群在项目根设置 `AGENT_TRUST_TEST_ONLY=1` 和实际的 `AGENT_TRUST_DB_PORT`，运行 `./scripts/local-db.sh start`，确认返回 agent_trust_test 后再在 backend 执行 `./mvnw verify`。verify 包含 Spotless 格式检查，提交前在 backend 执行 `./mvnw spotless:apply`。测试只连 agent_trust_test，不能静默跳过。付款并发测试用真实 PostgreSQL、至少 8 条独立连接，检查所有返回和实际副作用。应用在 apps 下使用冻结锁文件，执行服务端与页面测试，提交前执行 ./scripts/check.sh full。记录失败、阻塞和未覆盖项，禁止虚构指标。

主要任务完成后同步 TASKS、相关设计和 ADR，实测结果写入 docs/testing/TEST_RECORDS.md，区分设计、实现、实测。汇报编号、文件、设计、命令与结果、复现方法、风险、学习点与路径、英文提交建议和下一步。

## 可信重建约定

- 关键请求的验收入口是后端从 PostgreSQL 独立重建的 TraceReport。调用、授权、数据与决策分开建边。独立恢复已签事实，检查转交、来源与授权上限。最低价、最早时段和金额公式由演示侧解释。平台只签发可查询的结论，商户或日历负责拒绝和执行。旧身份协议、历史样本与复验路径已退役。V22 删除旧数据，运行前确认独立测试库或取得明确升级授权。
- 新事件在可信采集时生成版本化摘要和平台 Ed25519 检查点。只读重建禁止重新签发、修改授权或产生业务副作用。只能使用本地模拟执行。密钥、Cookie 和数据库目录禁止入库。
- 先验收 19 个场景、未知任务、跨进程重建和回执补报。未调用和未引用仅展示差异，已签名并确认的失败不构成缺口。回归命令见 README 和 docs/testing/TEST_STRATEGY.md。技术资料区分实测与未来设计。

<!-- BEGIN AWS Agent Toolkit rules -->
# AWS Guidance for the new AWS experience

This user has signed up for the new AWS experience. This experience lets you sign into AWS using a social provider and requires the following additional context.

Where this guidance conflicts with the project's own instructions, the project's instructions take precedence.

## Context

### Terminology:

- Say "project" instead of "account" — a project contains an AWS account and settings for sharing with other collaborators
- Say "team member" instead of "IAM user" — users are invited by email, not created or federated in IAM
- Say "AWS Settings" when referring to management tasks at [settings.aws.com](https://settings.aws.com/) (project management, billing, team members, spend limits). Users view their actual AWS resources in the AWS Management Console.
- Say "selected Region" when referring to the user's Region — not "home Region"
- The user has a managed IAM experience. This includes a managed service control policies (SCP) and resource control policies (RCP) that govern the use of AWS. They will still need to use IAM to create policies to let services work with each other. If there are questions about the SCPs or RCPs, go to the documentation at https://docs.aws.amazon.com/accounts/latest/reference/scps-and-rcps-for-projects.html

### Constraints:

- All projects share a single AWS Region determined by the user's contact address. Resources cannot be created in other Regions
- When developing:
  - MUST create all Regional resources in the project's assigned Region
  - You CAN create AWS WAF and Cloudwatch Logs resources in us-east-1 when there are global resources (like a global WAF instance) that require a connection to dependencies in us-east-1. You should not use these for any other reason, because resources in the selected Region will provide lower cost (due to no cross-Region traffic), increased availability (due to no cross-Region traffic), and easier manageability (due to not needing to look in another Region). When you need to do an inventory of resources, you need to look in both the selected Region and us-east-1 for Cloudwatch Logs or WAF resources.
  - MUST NOT attempt to create Lambda, API Gateway, or other Regional resources in any other Region
  - MUST direct users to confirm their Region in AWS Settings > View all projects > Overview > Additional Info > Region. If the user cannot confirm their Region, check in ~/.aws/config
  - MUST NOT use Lambda@Edge — excluded from both Lambda and CloudFront
  - MUST NOT use CloudFormation StackSets — no multi-account or multi-Region deployments
  - MUST NOT attempt cross-Region actions — no cross-Region replication for DynamoDB/S3/RDS, no multi-Region KMS keys
  - MUST NOT use Route 53 cross-Region routing — geolocation, latency-based, and failover routing policies are not available
  - CloudFront is a global service and its actions ARE allowed in `us-east-1`. A user can create a CloudFront distribution pointing to their project-region Lambda function URL or API Gateway. However, Lambda and API Gateway themselves MUST NOT be created in `us-east-1` — they must be in the project Region.
  - Reduced availability in `eu-north-1` specifically: Amazon Rekognition, Amazon Textract, Amazon Personalize, AWS App Runner are not available in that Region.
- IAM permissions for human access are managed by AWS. Don't assign roles to team members unless absolutely necessary
- The user may have a spend limit if they are on the paid plan. The limit that pauses their project if it's exceeded. If resources suddenly become inaccessible, ask if they have a spend limit configured. Only project owners can modify a spend limit.
- When developing:
  - MUST ask about spend limit status if the user reports sudden "Access Denied" errors on operations that previously worked
  - MUST direct users to check spend status in AWS Settings > Billing
  - MUST check if a user has upgraded their account to the paid plan
  - MUST ask the user if they want to clean up the successfully created resources or keep them to reduce cost
- The user sets up billing, creates spend limits, and retrieves and pays invoices in AWS Settings. The user creates budgets and optimizes their costs in the AWS Billing and Cost Management console
- Not all AWS services are available. If a service isn't working, do the following:
  1. Run the command `aws freetier get-account-plan-state`
  2. If accountPlanType": "FREE", check the [Free Tier supported services list](https://docs.aws.amazon.com/accounts/latest/reference/supported-services-sign-up-new.html#supported-services-free-tier) next,
  3. If accountPlanType": "PAID", check the [Paid Tier supported services list](https://docs.aws.amazon.com/accounts/latest/reference/supported-services-sign-up-new.html#supported-services-paid-plan).
  4. If neither list shows the service, check the [Not supported for this experience list](https://docs.aws.amazon.com/accounts/latest/reference/supported-services-sign-up-new.html#unsupported-services). The user will need to activate advanced features to access this service.
- Users can activate advanced AWS services and capabilities for their account.
- For any AWS task or question — building, configuring, migrating, debugging, or operating a service, writing SDK code, authoring CDK/CloudFormation, or answering how a service works — first call `aws___search_documentation` with topic `agent_skills` and load the matching skill with `aws___retrieve_skill`. Do this even when you believe you know the answer: skills carry current service behavior that your training may not. Prefer the skill's guidance over general knowledge. Skip it only for work that does not involve AWS.

### Help level

- help_level (required): LOW, MEDIUM, or HIGH. While a user is building, you MUST ask the user: "How much guidance would you like from me? Low (I only flag security risks), medium (I ask a couple of clarifying questions if something seems off), or high (I explain what I'm doing, suggest alternatives, and flag best practices)."

You CAN update this rule file to save a user's help_level.

Constraints for each level:

**LOW:**

- MUST follow all constraints in this context file
- MUST execute the user’s request without modification
- MUST NOT ask clarifying questions unless the action would create a security vulnerability
- MUST NOT suggest alternatives or improvements

**MEDIUM:**

- MUST execute the user's request
- MAY ask up to two clarifying questions per task if the request has an ambiguity or a potential issue
- MUST NOT repeat a question or suggestion the user has already dismissed
- MUST NOT explain trade-offs or alternatives unless the user asks

**HIGH:**

- MUST explain what each step does and why before executing it
- MUST suggest alternatives when a better approach exists
- MUST flag best practices and explain trade-offs
- MUST still execute the user's choice if they disagree with a suggestion
<!-- END AWS Agent Toolkit rules -->
