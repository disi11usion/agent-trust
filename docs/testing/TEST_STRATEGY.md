# 测试策略

## 本地提交前

首次建库见 [README](../../README.md#本地运行)。已有项目集群使用实际端口，下面以 55432 为例。确认返回 `agent_trust_test` 后再继续。各专项共用 `backend/target`，按顺序运行。

```sh
export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432
./scripts/local-db.sh start
# Confirm agent_trust_test before continuing.
(cd backend && ./mvnw spotless:apply)
./scripts/check.sh full
```

日常用 `./scripts/check.sh`，覆盖 Java 验证、两站单测、启动器和三条业务路径。`full` 包含五个代表场景，另跑 Rust、双站构建、部署检查、签名与契约、未知打印、必要转交、故障拒付、跨进程复验和 32 路同票付款。调整 Java 包或类名后，先在 `backend` 执行 `./mvnw clean verify`。

## 按改动选择专项

以下命令在仓库根执行，先完成 `full`。浏览器使用 Chrome、构建产物、临时身份和独立测试 schema。日志中不要复制 Cookie、令牌或私钥。

|改动|命令|
|---|---|
|14 项采购、5 项排期、多版授权及离线重建|`python3 -B -m scripts.integration.scenarios60`|
|18 种原话、153 种网页组合|`python3 -B -m scripts.integration.choices`|
|双站交接、工作台、桌面和手机|`python3 -B -m scripts.integration.browser`，可追加 `external/workspace.spec.ts`、`external/refocus.spec.ts`、`external/history.spec.ts` 或 `e2e/evidence.spec.ts`|
|未知业务、敏感字段、重建测量|`python3 -B -m scripts.integration.unknown_task --browser --measure`|
|转交缺口与公钥重启|`python3 -B -m scripts.integration.transfer_integrity --browser`|
|平台中断和双站隔离|`python3 -B -m scripts.integration.isolated_apps --browser`|
|声明凭证自然过期与续发|`python3 -B -m scripts.integration.renew`|
|委派、独立观察与[重建实验](../experiments/README.md)|`python3 -B -m scripts.experiments.evidence --browser --measure`|

结算专项运行 `python3 -B scripts/settlement-scenarios.py <模式>`。

|模式|检查|
|---|---|
|`core`|订单竞争、迟到回执、多次结论、同票与异票付款|
|`stress`|三轮各 32 用户，平台两处与商户四处强退。仅测强退可选 `crashes`|
|`reconfirm`|等待首张凭证自然到期后再次确认，约一分钟|
|`late-browser`|撤销后补报的回执和原执行依据|
|`all`|19 个场景、核心结算与压力恢复。多版授权仍须跑 `scenarios60`|

## 快速定位

在 `backend` 执行 `./mvnw -Dtest=TransferIntegrityTest test` 检查转交，链头缓存用 `-Dtest=VerifiedHeadsTest,VerifiedHeadsDatabaseTest`。在 `apps` 执行 `bun run vitest run trace/src/protocol` 检查报告展示。登记专项用 `python3 -B -m scripts.integration.manifest_test`。

## 升级与回退

只用可信的本地旧版 JAR 和临时 schema。改动前在旧版 `backend` 执行 `./mvnw -DskipTests package`，把产物另存到已忽略的 `.local/`。禁止对真实部署运行。

|专项|命令|
|---|---|
|旧规则历史在新版下复验|`python3 -B -m scripts.integration.legacy_replay /绝对路径/旧版.jar`|
|V23 升级与只读回退|`python3 -B -m scripts.integration.upgrade .local/e76/baseline.jar`|
|旧版转交缺口|`python3 -B -m scripts.integration.transfer_integrity .local/e79/base.jar --browser`|
|V25 升级后的公钥退役|`python3 -B -m scripts.integration.key_retirement .local/b1-base.jar`|

## 已知限制

只使用本地模拟。4 核 Linux 容器曾在 32 用户压力下出现 `EVIDENCE_REJECTED`，16 用户通过，原因未确定。开发机通过不能排除该问题。Flyway 的已验证版本和 Vite 包大小警告见[验收记录](TEST_RECORDS.md)。
