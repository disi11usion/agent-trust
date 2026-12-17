# 交接文档：领域插件化重构（阶段 0～3 及排期接入）

写给接手的开发者或编码代理。假设你有这个仓库，但没有参与之前的对话。读完本文再看 [README](../README.md)、[AGENTS.md](../AGENTS.md)（开发约定，必须遵守）和 [ACTION_DOMAIN.md](architecture/ACTION_DOMAIN.md)。

截至 2026-12-17，`dev` 分支包含阶段 0～3（PR 1、3、4 已合入，合入后 dev 上的 CI 通过）。排期接入 HTTP 和工作台在本文所在的 PR 中。

---

## 1. 项目是什么

AgentTrust 在多智能体执行副作用（下单、付款、预订）之前，从数据库里签了名的证据**独立重建**出请求的完整因果前缀，再由网关决定放行、拒绝或交给用户确认。它关心的不是"最后结果对不对"，而是"这个请求是怎么来的"：用户确认了什么范围、每次调用拿到了什么输入、哪些数据被采用了、哪些被漏掉了。

全部是本机确定性模拟：没有真实模型、支付或日历。信任边界见 [TRUST_MODEL.md](architecture/TRUST_MODEL.md)。

## 2. 重构历史

|阶段|PR / 提交|内容|行为变化|
|---|---|---|---|
|0 规范|PR 1：`76b8cf8`、`b4c68cf`、`176b3d5`|加 Spotless（palantir-java-format，`verify` 会检查格式）；字符串状态改成枚举（`Verdict`、`TaskStatus`、`ExecutionCheck.Phase`、`TraceReport.Status/Verification`）；锁定前端依赖版本|无，JSON 和入库值不变|
|1 拆包|PR 1：`de5d55d`、`8267bfd`、`f97cd89`|后端按功能分包；`ProcurementRepository` 按表拆分；Controller 分成写侧和读侧；前端分为 `app/`、`lib/`、`features/`|无|
|2 领域接口|PR 3：`3688624`，[ADR 0007](adr/0007-action-domain.md)|`ActionDomain` 接口，`ProcurementDomain` 作为第一个实现；并行调用拆成通用的 `TracedInvocations` 和采购的 `ProcurementAgents`；演示移到 `procurement.demo`|无，签名域标识保持 `procurement-v1`|
|3 领域中立|PR 4：`8f1812b`、`61b85ad`、`b271b2d`，[ADR 0008](adr/0008-domain-neutral-gateway.md)|网关执行交给 `Executor`；Flyway V4 让意图表和授权表不再写死采购字段；`DomainRegistry` 按任务选领域；第二个领域 `scheduling-v1`（V5）；README 重写并引用论文|报告字段 `paymentPreview` 改名为 `requestPreview`；遥测 span `agenttrust.payment_request` 改为 `agenttrust.execute_request`|
|3+ 排期接入|本 PR|`DomainService` 接口；TaskController 按任务的领域路由 confirm / approve；`POST /api/tasks` 接受 `domain`；工作台可新建并追溯排期任务|`/api/tasks` 列表多了 `domainId`；确认请求的 `inputs` 从枚举改为字符串（未知值返回 400）|

更早的 `5fa9218` 是一次论文方法实验（前缀分析、副作用审计、归因、成功轨迹基线），已在 `1685ceb`（[ADR 0006](adr/0006-trace-first.md)）中撤下。`docs/learning/08～11` 和 `RESEARCH_MAPPING.md` 是那次实验的历史记录，**对应的代码已经不存在**。

## 3. 架构

```
web ──► workflow (TaskWorkflow, DomainService) ──► gateway (CriticalGateway) ──► domain.executor()
 │                      │                                 │
 │                      ▼                                 ▼
 └──► trace (TraceService) ◄── evidence (签名、验签、建图) ◄── authorization / task 仓储
                         ▲
              domain (ActionDomain, DomainRegistry)
                         ▲
          procurement/*  ·  scheduling/*   （领域实现）
```

- **evidence**：事件格式、规范编码 `Canonical`、Ed25519 `PlatformKeys`、只追加的 `EvidenceRecorder`、`EvidenceGraph`（DAG、前缀、反向 BFS）、`EvidenceVerifier`。这个包不依赖任何业务包。
- **trace**：`TraceService.snapshot / review / assess`，`TraceReconstructor` 生成 `TraceReport`，`ParameterLineage` 提供通用血缘工具。只读，不签发任何东西。
- **gateway**：`CriticalGateway`（唯一能产生副作用的路径）、`Assessment.evaluate`（由领域规则得出 ALLOW / DENY / REQUIRE_APPROVAL）、`ExecutionCheck`（把已签请求、裁决行、结果事件和领域台账逐条配对）、`Executor` 接口。
- **workflow**：`TaskWorkflow`（提交、首次确认、执行、撤销，所有领域共用）、`DomainService`（领域自己的确认和补充授权）。
- **domain**：`ActionDomain` 接口和 `DomainRegistry`。
- **authorization / task**：领域中立的 `Intent(type, actions, limits)`、`Grant`、仓储。
- **runtime**：`TracedInvocations`，在虚拟线程上并行调用工具，超时、异常、非法结果由核心记录。

### 一次请求的生命周期（以采购为例）

1. `POST /api/tasks {originalRequest, domain}` → `TaskWorkflow.submit`：`domain.intent(text)` 解析原文，写 `tasks`（带 `domain_id`）、`user_intents`，签发 ROOT 事件。
2. `POST /api/tasks/{id}/confirm {version, inputs}` → `TaskController` 按任务的 `domain_id` 找到 `DomainService` → `TaskWorkflow.confirm`：加锁，验 ROOT，比对意图，写 `authorizations`，签发 AUTHORIZE（快照由 `domain.authorizationScope` 生成）→ 运行该领域的智能体，把每个委托、受理、工具结果、决策记成事件 → 得到一个 EXEC_REQ → `CriticalGateway.enter`。
3. 网关：`TraceService.snapshot` 验整段历史、取目标前缀 → `assess`（重算授权快照并比对 → `Assessment.evaluate` → 领域的 `checkEvidence / lineage / checkRequest / approvalReason`）→ 检查授权是否仍然有效（加锁）→ `executor.precondition` → 写 `policy_decisions` 并签发 VERDICT → ALLOW 时 `executor.commit` 写台账并签发 EXEC_RESULT → `executor.next` 可能提出下一个请求（采购：付款）。
4. FOLLOW_UP 请求由 `POST /api/events/{id}/execute` 触发（`TaskWorkflow.execute` → `CriticalGateway.execute`）；已经提交过的请求按台账重放，不会再执行一次。
5. `GET /api/events/{id}/trace-report`（或 `POST .../reconstruct`）由 `TraceService.review` 只读生成报告。

## 4. 扩展点

### ActionDomain（`domain/ActionDomain.java`）

|分组|方法|作用|
|---|---|---|
|范围|`intent(request)`|把原文解析成 `Intent`。不支持的文本抛 400|
||`approvedIntent(request, candidate)`|REQUIRE_APPROVAL 之后的替换授权；不支持就返回空|
||`authorizationScope(request, intent, grant, candidate)`|签进 AUTHORIZE 的快照。重建时会用数据库行重算并逐字段比对，**任何改动都会让旧任务变成 SNAPSHOT_MISMATCH**|
|规则|`evidenceProfile()`|签名域标识，以及免授权 / 只可提议的动作|
||`sideEffectActions()`、`roleAction(agentId)`、`requestFields()`|副作用动作、角色到动作的映射、请求字段|
||`checkEvidence`、`lineage`、`checkRequest`、`approvalReason`|完整性规则、字段来源、策略、需要用户确认的理由|
|副作用|`executor()`、`ledger(taskId)`|写入与只读对账|

### Executor（`gateway/Executor.java`）

`stage(action)` 返回 INLINE（在确认流程内裁决）或 FOLLOW_UP（等用户触发，提交后任务完成）；另有 `resourceField(action)`、`precondition(request)`、`commit(request, requestHash, decisionId)`、`next(writer, result, inputs)`。`commit` 返回的字段会签进 EXEC_RESULT，必须包含 `resourceField`，并且和 `ExecutionCheck.Ledger.confirm` 返回的值一致。

### DomainService（`workflow/DomainService.java`）

`domainId()`、`confirm(task, user, version, inputs)`，以及可选的 `approve(...)`。`inputs` 是演示场景名，用 `DomainService.scenario(Enum.class, name)` 解析，未知值返回 400。

### 两个现有实现

|项|采购 `procurement-v1`|会议排期 `scheduling-v1`|
|---|---|---|
|原文模板|`比较两家商户，购买最低价的同款机械键盘，预算500元` 等（`PurchaseIntent`）|`为ann,bob预约一个30分钟会议`（`MeetingIntent`，2～4 人，30 / 60 分钟）|
|动作|SEARCH、COMPARE、CREATE_ORDER（INLINE）、PAY（FOLLOW_UP）|LOOKUP、SCHEDULE、BOOK_MEETING（INLINE）|
|典型发现|OMITTED_QUOTE、NOT_LOWEST、PAYEE_CHANGED、BUDGET|OMITTED_ATTENDEE、SLOT_CONFLICT、NOT_EARLIEST|
|台账|`orders`、`mock_payments`|`meeting_bookings`|
|演示场景|`procurement/demo/Scenario`|`SchedulingService.Scenario`，日历固定在 `SchedulingService.CALENDAR`|

## 5. 数据库迁移

Flyway 只能追加，**禁止修改已经应用过的脚本**。

|版本|内容|
|---|---|
|V1|任务、意图、授权、委托、事件、订单、裁决、模拟付款|
|V2|签名信封、有类型的依赖边、边校验触发器|
|V3|签名信封同时接受 schema 1 和 2；裁决绑定请求摘要|
|V4|`tasks.domain_id`；意图和授权表的采购列折叠进字符串值 jsonb `limits`（`jsonb_path_exists` 保证值都是字符串）；采购约束改为只对本领域生效的 `procurement_intent` / `procurement_authorization`；组合外键 `(task_id, domain_id)` 把领域锁在任务上；`policy_decisions.action` 改为通用格式检查。现有行按原值回填|
|V5|排期领域的约束和 `meeting_bookings`|

V4 回填后，旧的 AUTHORIZE 快照重算仍然相等，这一点已经实测：用改动前的 JAR 写入数据，再用新 JAR 迁移，六份 trace-report 除字段改名外完全一致。详见 [TEST_STRATEGY](testing/TEST_STRATEGY.md)。

## 6. 不能破坏的不变量

1. **领域标识签进每个检查点。** `procurement-v1` 和 `scheduling-v1` 永远不能改名，否则已有签名全部失效。验签用的是任务行上的 `domain_id`，同一份证据拿另一个领域去验会失败。
2. **签名格式**（`Canonical`、`Evidence.digest / checkpoint`、`Evidence.SCHEMA = 2`）。改动等于开一个新 schema 版本，需要迁移并保留对旧版本的只读验签。schema 1 的任务只能读，不能续写。
3. **`authorizationScope` 的输出**必须对旧数据逐字段稳定（参见 `ProcurementDomain.authorizationScope` 的注释）。
4. **只读重建**不签发、不修改授权、不产生副作用。网关在同一个持锁事务里完成重建、裁决和写入。
5. AGENTS.md 里的约束：JdbcClient 加命名参数，不用 ORM；金额用 BIGINT 存最小单位；测试只连 `agent_trust_test`；提交前执行 `./mvnw spotless:apply`。

## 7. 新增一个领域

1. 新建包 `com.agenttrust.<name>`：一个 `XxxIntent`（解析原文 → `Intent`）、`XxxDomain implements ActionDomain`（`@Component`）、`XxxExecutor implements Executor`、`XxxLedger implements ExecutionCheck.Ledger`、仓储、智能体（用 `TracedInvocations`）、`XxxService implements DomainService`（`@Service`）。可以直接照着 `scheduling/` 写，它是最小的完整样例。
2. 追加迁移 V6：给 `user_intents` 和 `authorizations` 各加一条 `CHECK (domain_id <> 'xxx-v1' OR (...))`，再建自己的台账表，用外键绑定 `policy_decisions(task_id, id, action, decision)` 和 `execution_events(task_id, id, authorization_version)`。
3. 测试：参照 `SchedulingIntegrationTest`，至少覆盖 ALLOW 后台账配对为 COMMITTED、一个"签名全部有效但输入被遗漏"的拒绝、换一个领域标识验签失败。
4. 前端：在 `features/setup/Setup.tsx` 的 `domains` 里加一项并写表单；在 `Inspector.tsx` 的 `fieldNames` 和原因说明、`Canvas.tsx` 的 `shortNames`、`Workbench.tsx` 的 `requestNames` 里加文案；在 `e2e/workbench.spec.ts` 加一条用户旅程。

## 8. 构建与测试

```sh
./scripts/local-db.sh start && ./scripts/init-keys.sh       # 仓库根目录
cd backend && ./mvnw verify                                 # 105 项，含 Spotless 检查
python3 scripts/restart-test.py                             # 4 个 JVM，最后一个只有公钥、只读连接
cd frontend && bun install && bun run build && bun run test && bun run test:e2e   # Vitest 5，Chrome 11
```

CI（`.github/workflows/ci.yml`）只在 PR 指向 **main** 或 push 到 main / dev 时运行，所以指向 dev 的 PR 本身不跑 CI。本轮开发在容器里用的是 PostgreSQL 16，CI 用 19。

## 9. 已知缺口和技术债

- `CriticalGateway.Outcome` 的 `paymentRequestId`、`receipt` 沿用采购命名，实际含义是"后续请求 ID"和"台账资源"。改名会影响 `scripts/restart-test.py` 和外部调用方。
- `TaskRepository.history` 里的 `paid` 直接查 `mock_payments`，这是核心对采购表的依赖。可以改成由领域提供一个"终态标签"。
- 网关 FOLLOW_UP 前置核对失败时的原因码仍叫 `UNVERIFIED_ORDER`，带着采购语义。
- `ActionDomain` 依赖 `gateway` 包（`Executor`、`ExecutionCheck`），`gateway` 又依赖 `domain`，包之间有循环。可以把这两个接口移到 `domain`。
- 排期领域：没有找不到共同空闲时段的处理（`Slots.earliest(...).orElseThrow()` 会变成 500）；没有并发测试；日历是固定数据。
- 前端各领域的表单和文案是硬编码的，没有 `GET /api/domains` 之类的描述接口。
- 没有 PostgreSQL 19 上的本地实测记录（CI 有）。`ROADMAP.md` 里的中断恢复、跨进程身份、防回滚锚点都还没做。

## 10. 建议的下一步

1. 清理上面列的命名和依赖债（Outcome 字段、`paid`、包循环）。这些都是小改动，但会改 API，需要同步更新 `restart-test.py`。
2. 用 `GET /api/domains` 返回领域、场景和字段名，让前端不再硬编码。
3. 排期的"无可用时段"改成签名的 FAILURE 事件，而不是抛异常。
4. 如果要接真实模型或工具：按 AGENTS.md，模型输出只能作为不可信输入，走结构化 DTO 和超时；不能在数据库事务里等待模型。这需要先改 `TracedInvocations` 和事务边界，建议先写 ADR。
5. 中断恢复（ROADMAP 第 1 条）需要独立提交的开始记录和可重入的状态机，改动面最大，建议放在最后。

## 11. 审核重点

审核这次改动时，建议重点看：

- `CriticalGateway.rule`：INLINE 和 FOLLOW_UP 两条路径的分支、重放条件、`precondition` 与 `UNVERIFIED_ORDER` 的顺序，是否和重构前的 `commitOrder / commitPayment / checkPaymentLock / replayPayment` 等价（重构前的实现可以看 `8ae2cf2`）。
- `TraceService.assess`：替换授权的链条核对（候选请求 → VERDICT → REVOKE → AUTHORIZE v2）现在是通用逻辑，"能不能替换"由 `approvedIntent` 决定。
- `V4__domain_neutral_scope.sql`：回填是否完整，按领域生效的 CHECK 是否覆盖了 V1 的所有约束。
- `ProcurementDomain.authorizationScope` 是否和 V1～V3 时期的 `Grant.snapshot` 逐字段一致。
- `TaskController.service(...)` 在锁外读取 `domain_id` 来路由，各服务在锁内会再检查一次（`TaskWorkflow.confirm` 要求 `task.domainId().equals(domainId)`；`ProcurementService.runApproval` 同样检查）。
