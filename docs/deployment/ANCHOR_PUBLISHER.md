# 历史锚点发布器

发布器是一个独立进程，它完整核验已提交的历史，再把最新高度写到数据库之外。数据库以后如果回退，平台可以据此发现。锚点保护什么、不保护什么，见[信任模型](../architecture/TRUST_MODEL.md#历史锚点)，设计取舍见 [ADR 0018](../adr/0018-automatic-anchors.md)。

## 选择运行模式

|设置|行为|
|---|---|
|均未配置|没有库外下界|
|只配置 `agenttrust.anchors`|启动时装入静态文件，不会自动推进|
|另配置 `agenttrust.anchor-guard`|业务服务或只读进程动态核对受保护版本和工作清单|
|再配置 `agenttrust.publish-anchors=true`|独立的非 Web 进程，执行一次或定时全量核验并推进|

## 首次准备

1. 按[手工保存](../architecture/TRUST_MODEL.md#手工保存)的步骤导出并核实初始清单，每个任务一行，不能为空。已有下界时必须先加载它完成核验，禁止改用空目录重新开始。
2. 把完全相同的字节写入工作清单文件，以及保护目录下的 `0.pins`。
3. 两个位置都放在数据库目录之外，工作清单不能放进保护目录。不要提交这些文件，也不要通过不可信渠道分发。

发布者只需要读取项目库和公钥目录，以及创建新版本和更新工作清单的权限。业务服务只读锚点，不能持有保护目录的写权限。

文件权限、目录继承和其他系统用户的读权限要在部署环境中验证，特别是临时文件改名后是否仍可读取。本机实验只隔离了进程和目录，使用的是同一个系统用户。

## 启动发布器

在 `backend` 下使用本机 JAR。三个变量分别指向受信公钥目录、工作清单文件和保护目录，示例连接本机测试库：

```sh
java -jar target/agent-trust-0.1.0-SNAPSHOT.jar \
  --spring.main.web-application-type=none --spring.flyway.enabled=false \
  --spring.datasource.hikari.read-only=true \
  '--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test' \
  --agenttrust.verify-only=true --agenttrust.keys="$PUBLIC_KEYS" \
  --agenttrust.anchors="$MANIFEST" --agenttrust.anchor-guard="$GUARD" \
  --agenttrust.publish-anchors=true --agenttrust.anchor-interval-ms=5000
```

业务进程配置相同的 `anchors` 与 `anchor-guard` 路径，不启用 `publish-anchors`。它每次复验都核对工作清单，不需要重启就能看到更新。

- `anchor-interval-ms` 是上一轮完成后的等待时间，最短 1000 ms。默认值 0 表示只运行一次。
- 发布器默认只更新已登记的任务。`--agenttrust.anchor-enroll=true` 会扫描当前 schema 的全部任务，只有这组公钥能核实所有任务时才适用。多套独立测试密钥共用的历史库不宜开启。

锚点文件的读写与校验由 `AnchorJournalTest` 覆盖，目前没有跨进程的专项脚本。

## 故障处置

|现象|含义|处理|
|---|---|---|
|`ANCHOR_PUBLISHED changed=false`|没有新版本，也可能刚修复了上次中断的工作清单|无需处理|
|`ANCHOR_MANIFEST_MISMATCH`|两份存储不同步，发布过程中读者也可能短暂拒绝|确认发布器状态。工作清单只落后一个版本时，重跑发布器，复核成功后即可恢复|
|文件损坏、版本回退或编号有缺口|保护目录不可信|暂停写入，依据独立备份排查。不要删除版本，也不要覆盖已有基线|
|查询返回 422，`check` 为 `ANCHOR`|数据库历史达不到已保存的下界|暂停写入，核查数据库恢复点、历史公钥和独立版本，再从可信副本恢复。旧签名有效不足以证明可以重复付款|

发布器遇到异常会退出，要监控退出状态和最后成功时间。发布停滞时，业务进程仍执行已有的下界，但还没有固定的新业务不受保护。

锚点只覆盖已提交的主链。未提交的操作和执行方台账不在其中，台账由[对账](../protocol/TRACE_REPORT.md#授权执行与对账状态)独立核对。
