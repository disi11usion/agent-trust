# TRUST-26 · 自动更新与防回滚

## 选择运行模式

|设置|行为|
|---|---|
|均未配置|无库外下界|
|只配置 agenttrust.anchors|保留 TRUST-23 的静态文件，启动时装入|
|另配置 agenttrust.anchor-guard|业务服务或只读读者动态核对受保护版本和工作清单|
|再配置 agenttrust.publish-anchors=true|独立非 Web 进程，执行一次或定时全量核验并推进|

## 初始保管

以 [TRUST-23](TRUST_MODEL.md#trust-23--可选历史下界) 的公钥读者导出并核实初始清单。已有下界时必须先加载已有下界核验，禁止改用空目录重新学习。每个任务一行，清单非空。保管者将完全相同的字节放入工作清单文件，以及独立保护目录下的 `0.pins`。两个位置在数据库目录之外，工作清单不能放进保护目录。不要提交这些文件或在不可信渠道分发。

发布者只需项目库读取权限、公钥目录、创建新代和更新工作清单的权限。业务服务只读锚点，不能持有保护目录写权限。文件权限、目录继承和不同系统用户的读权限需在部署处验证，特别是临时文件原子改名后的可读性。本机实验只做了进程与目录分离，使用同一系统用户。

## 独立进程

在 backend 下使用本机 JAR。示例变量分别指向受信公钥目录、工作清单文件和保护目录。此示例连接本机独立实验用测试库，实际回归请直接使用仓库根的 `python3 scripts/anchor-test.py`，脚本为本次实验隔离 schema 和密钥。

```sh
java -jar target/agent-trust-0.1.0-SNAPSHOT.jar \
  --spring.main.web-application-type=none --spring.flyway.enabled=false \
  --spring.datasource.hikari.read-only=true \
  '--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test' \
  --agenttrust.verify-only=true --agenttrust.keys="$PUBLIC_KEYS" \
  --agenttrust.anchors="$MANIFEST" --agenttrust.anchor-guard="$GUARD" \
  --agenttrust.publish-anchors=true --agenttrust.anchor-interval-ms=5000
```

业务进程也需同时指定相同的 anchors 与 anchor-guard 路径，不启用 publish-anchors。每次验签都核对工作清单，不需要重启才能看到更新。间隔为上轮完成后的等待时间，最短 1000 ms，缺省 0 表示单次运行。默认只更新已登记任务。显式 `--agenttrust.anchor-enroll=true` 扫描当前 schema 的全部任务，只有所有任务都可由这组公钥核实时才适用。多套独立测试密钥共用的历史库不宜开启。

## 故障处置

- `ANCHOR_PUBLISHED changed=false` 表示没有新代，之前中断的工作清单也可能刚被修复。进程遇到异常退出，需监控退出状态和最后成功时间。业务进程仍执行已见证的下界，发布停滞并不会阻止尚未被见证的新业务。
- `ANCHOR_MANIFEST_MISMATCH` 表示两份存储不同步。发布进行中读者也可能短暂拒绝。确认发布者状态；若工作清单仅落后一代，重跑发布器可在复核成功后恢复。损坏、跨代回退和代号缺口应暂停写入，依据独立备份排查。不要删代或覆盖已有基线。
- `ANCHOR_TRUNCATED`、`ANCHOR_MISMATCH` 或 `ANCHOR_TASK_MISSING` 表示数据库无法满足下界。暂停写入，核查数据库恢复点、历史公钥和独立版本，再从可信副本恢复。旧签名有效不足以证明可以重复付款。
- 见证仅覆盖已提交的主链。未观察到的提交、独立开始记录、分析建议和本地台账不在滚动摘要之中。台账仍由 TraceReport 的 execution 独立核对。
