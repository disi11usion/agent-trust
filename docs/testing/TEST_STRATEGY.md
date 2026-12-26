# 测试策略

这篇说明改动之后该跑哪些测试。每轮的实测数字和当时遇到的问题见[验收记录](TEST_RECORDS.md)，脚本目录见 [scripts](../../scripts/README.md)。

## 按改动选择测试

|使用时机|命令|覆盖范围|
|---|---|---|
|日常开发|`./scripts/check.sh`|Java 完整验证，应用服务端与页面单测，本地启动器。在一个隔离栈里跑标准采购、调高金额和正常会议|
|提交前，或修改签名、授权、存储|`./scripts/check.sh full`|替代日常命令。增加登记、退役与轮换，契约版本切换，对账分类，5 个代表场景，独立重建，未知打印，必要转交缺失，篡改，故障拒付和 32 路同票付款|
|19 个场景和多轮授权|`python3 -B -m scripts.integration.scenarios60`|14 组采购、5 组排期、扩权和只读重建|
|全部网页选项|`python3 -B -m scripts.integration.choices`|18 种原话、153 种组合。检查比价签收与引用、两次确认先于委派、两个签名方各自的委派链、唯一付款及未确认的旁支|
|订单和异票结算|`python3 -B scripts/settlement-scenarios.py core`|迟到回执、多次结论，以及同票和异票付款|
|并发、补报与进程恢复|`python3 -B scripts/settlement-scenarios.py stress`|在 full 之后运行。三轮各 32 用户，以及六处强退|
|凭证到期与再次确认|`python3 -B scripts/settlement-scenarios.py reconfirm`|等待首张凭证自然到期，约一分钟|
|工作台|下方的浏览器命令|主路径与旁支，结论绑定，来源和字段图，历史授权，偏移，访问控制，以及过期响应隔离|

`check.sh backend` 只跑完整后端组，`check.sh all` 与 full 相同，`settlement-scenarios.py all` 仍可单独使用。

所有命令共用 `backend/target`，请依次执行。Rust 专项、页面生产构建、部署检查和并发付款只在 full 中运行。修改包名后，先清理 `target`。

### 改到某一部分时

|改动|最快的检查|
|---|---|
|必要转交|在 `backend` 执行 `./mvnw -Dtest=TransferIntegrityTest test`|
|链头验签|在 `backend` 执行 `./mvnw -Dtest=VerifiedHeadsTest,VerifiedHeadsDatabaseTest test`|
|历史授权与偏移面板|在 `apps` 执行 `bun run vitest run trace/src/protocol/history.test.ts trace/src/protocol/DriftPanel.test.tsx`|
|调用链折叠与分层|在 `apps` 执行 `bun run vitest run trace/src/protocol/steps.test.ts trace/src/protocol/foldSteps.test.ts`|
|工作台交互|在运行中的独立栈执行 `(cd apps && STACK_UI_PORT=<业务端端口> bun run test:e2e external/workspace.spec.ts external/refocus.spec.ts)`|
|历史回执与起点切换|同上，改跑 `external/history.spec.ts`|
|采购证据演示|在 full 之后执行 `python3 -B -m scripts.integration.browser e2e/evidence.spec.ts`，分别在 1440 和 390 像素下从业务端进入两条委派链、比价签收和主路径完整但授权范围有缺口的结论|
|契约与目录|`python3 -B -m scripts.integration.manifest_test`|

## 完整验收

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

- 浏览器专项复用 full 构建的页面，各用临时身份和测试 schema，不需要停止已有服务。
- 首次初始化测试库见 [README](../../README.md#本地运行)。使用已有集群时，先设置实际的 `AGENT_TRUST_DB_PORT`。
- 检查日志时，不要复制 Cookie、令牌或私钥。
- 项目里如果已有 Vite 在运行，它会占用开发锁。测试栈要使用独立的工作目录，或改用构建产物。

### 需要额外准备的专项

|专项|命令|
|---|---|
|声明凭证自然到期与续发|`python3 -B -m scripts.integration.renew`|
|追溯重建实验|`python3 -B -m scripts.experiments.evidence --browser --measure`，步骤见[重建实验](../experiments/README.md)|
|迟到回执|`python3 -B scripts/settlement-scenarios.py late-browser`|
|平台与商户强退|`python3 -B scripts/settlement-scenarios.py crashes`|

以下专项要用升级前单独保存的历史版本 JAR，在临时 schema 中切换新旧程序。只使用可信的本地构建，不得对真实部署运行：

|专项|命令|
|---|---|
|旧规则历史在新版下复验|`python3 -B -m scripts.integration.legacy_replay /绝对路径/旧版.jar`|
|V23 升级与只读回退|`python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar`|
|旧版转交缺口|`python3 -B -m scripts.integration.transfer_integrity .local/e79/base.jar --browser`|
|V25 升级后的公钥退役|`python3 -B -m scripts.integration.key_retirement .local/b1-base.jar`|

旧 JAR 在改动生产代码前用 `(cd backend && ./mvnw -DskipTests package)` 构建，再复制到已忽略的 `.local/`。

## 已知限制

- 没有做过真实付款，也没有调用真实模型。
- 在 4 核 Linux 容器中，三轮各 32 用户的压力专项曾出现 `EVIDENCE_REJECTED`，降到 16 用户后通过。同一专项在开发机通过，容器内的原因尚未确定。
- Flyway 提示 PostgreSQL 19 高于其验证过的版本 18。
- Vite 提示有构建产物超过 500 kB。
