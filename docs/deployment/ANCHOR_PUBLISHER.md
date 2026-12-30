# 历史锚点发布器

独立发布器复验已提交历史，把每个任务的最低可信位置存到库外。保护范围见[信任模型](../architecture/TRUST_MODEL.md#历史锚点)。

## 选择运行模式

|设置|行为|
|---|---|
|均未配置|没有库外下界|
|只配置 `agenttrust.anchors`|启动时装入静态文件，不会自动推进|
|另配置 `agenttrust.anchor-guard`|业务服务或只读进程动态核对受保护版本和工作清单|
|再配置 `agenttrust.publish-anchors=true`|独立的非 Web 进程，执行一次或定时全量核验并推进|

## 首次准备

1. 按[手工保存](../architecture/TRUST_MODEL.md#手工保存)核验并导出非空清单。已有下界时先加载旧清单，禁止从空目录重建。
2. 把完全相同的字节写入工作清单和保护目录的 `0.pins`。两者都在库外，工作清单放在保护目录之外。禁止提交或经不可信渠道分发。
3. 发布器只读数据库和公钥，独占两处锚点写权限。业务进程只读。验证改名后文件的属组与权限。本机实验只隔离进程和目录，共用系统用户。

## 启动发布器

在 `backend` 执行。`PUBLIC_KEYS` 是受信公钥目录，`MANIFEST` 是工作清单，`GUARD` 是保护目录。

```sh
java -jar target/agent-trust-0.1.0-SNAPSHOT.jar \
  --spring.main.web-application-type=none --spring.flyway.enabled=false \
  --spring.datasource.hikari.read-only=true \
  '--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test' \
  --agenttrust.verify-only=true --agenttrust.keys="$PUBLIC_KEYS" \
  --agenttrust.anchors="$MANIFEST" --agenttrust.anchor-guard="$GUARD" \
  --agenttrust.publish-anchors=true --agenttrust.anchor-interval-ms=5000
```

业务进程配置相同路径，不启用 `publish-anchors`。每次复验都读最新下界。

- `anchor-interval-ms` 默认 0，只运行一次。循环模式每轮完成后至少等 1000 ms。
- 默认只更新已登记任务。`--agenttrust.anchor-enroll=true` 会扫描当前 schema，要求同一组公钥能验证全部任务。
- `AnchorJournalTest` 覆盖文件读写与校验，尚无跨进程专项脚本。

## 故障处置

|现象|含义|处理|
|---|---|---|
|`ANCHOR_PUBLISHED changed=false`|没有新版本，也可能刚修复了上次中断的工作清单|无需处理|
|`ANCHOR_MANIFEST_MISMATCH`|两份存储不同步，发布过程中读者也可能短暂拒绝|确认发布器状态。工作清单只落后一个版本时，重跑发布器，复核成功后即可恢复|
|文件损坏、版本回退或编号有缺口|保护目录不可信|暂停写入，依据独立备份排查。不要删除版本，也不要覆盖已有基线|
|查询返回 422，`check` 为 `ANCHOR`|数据库历史达不到已保存的下界|暂停写入，核查数据库恢复点、历史公钥和独立版本，再从可信副本恢复。旧签名有效不足以证明可以重复付款|

异常会让发布器退出。监控退出状态和最后成功时间，停滞期间新增历史不受保护。锚点不覆盖未提交操作或执行方台账，另做[对账](../protocol/TRACE_REPORT.md#授权执行与对账状态)。
