# 平台级签名与检查点

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

## 编码

[Canonical.java](../../backend/src/main/java/com/agenttrust/evidence/Canonical.java) 定义项目私有二进制格式 AgentTrust/1。不是 JSON 标准签名格式。按 DataOutputStream 大端编码，前置域字符串和字段列表。标签 0 到 8 依次为 null、字符串、UUID、long、int、时间、枚举、映射、列表。字符串为 UTF-8，长度用 32 位字节数。UUID 为高低两个 64 位字。时间为 epoch 秒及微秒，拒绝更高精度。枚举编码名字。列表与映射前置元素数，扁平字符串键按 Java 字符串自然序排序，集合型依赖按各引用摘要的十六进制字典序排序。拒绝浮点和未知字段类型。数据库 JSONB 的输入输出只接受字符串值，金额以整数分表示。

## 绑定与验证

以 [Evidence.java](../../backend/src/main/java/com/agenttrust/evidence/Evidence.java) 的固定参数顺序为准。H 为带域的 SHA-256，结果为小写十六进制字符串。以下是简化伪代码。

```text
dep = H("dependency", kind, upstreamId, upstream.eventHash)
node = H("event", schema, task, id, root, no, type, agent, parent,
         attempt, delegation, authorization, version, action, input,
         output, source, status, occurredAt, sort(all dep))
history = H("history", previousHistoryOrNull, node)
request = H("command", task, id, agent, authorization, version, action, output)
proof = Ed25519.sign(ASCII(H(domain, schema, task, root, id, no, type,
        authorization, version, authorizationEventHash, node, history,
        action, request, policyVersion, keyId, occurredAt)))
```

- 根节点授权摘要为空，AUTHORIZE 自身摘要即授权基准。授权域 authorization，关键请求域 request，其他事件域 checkpoint。签名是平台见证，用户未使用个人签名。未采集的技术 trace/span、耗时、连接信息不纳入签名。
- 写入时由可信运行时签发。只读重建只验签，不能以当前数据库内容重新签发历史。签名检查对保存的摘要进行验证，重新计算内容哈希是另一项检查。修改正文后可能出现签名本身仍真但内容不匹配，整体必须拒绝。
- 全历史前缀包含该时点已记录的所有旁支。允许验证旧快照，不允许用旧报告直接付款。执行时锁任务、核对当前请求、授权和后续事件。完整旧库恢复仍可能重放，可选独立文件仅保护已登记的前缀。
- 原始授权快照中的动作、预算、币种等与数据库 Grant 复核。撤销是后续可变状态，历史授权摘要保留。签名覆盖 DELEGATE 中的权限，读取以该快照为依据。policy_decisions 的决策和主因需同已签 VERDICT 对照，rule_results 明细与 first_deviation_event_id 以重新计算为准，不单独作密码学证明。

## 本地密钥

运行 scripts/local/init-keys.sh 用 OpenSSL 生成独立 Ed25519 密钥，文件位于根目录 .local/evidence-keys，目录限当前用户，私钥 PKCS#8、公钥 X.509 DER。keyId 是受信公钥 DER 的 SHA-256。Java [JCA 标准算法](https://docs.oracle.com/en/java/javase/25/docs/specs/security/standard-names.html)和 [Signature API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/security/Signature.html) 完成运行时签验。采用 [RFC 8032](https://www.rfc-editor.org/rfc/rfc8032.html) 定义的 Ed25519，消息为上述摘要文本。

注册表默认只有本地当前公钥，可显式加载已核准的历史公钥，不读取数据库提供的公钥。未知 keyId、错签和密钥缺失均不能放行。脚本不会补齐残缺密钥对。若目录丢失，先恢复原备份，新生成的键无法核验旧数据。ephemeral-test 仅用于自动化测试。没有轮换服务、KMS、独立时间戳或跨域证明。

## 双摘要与版本

```mermaid
flowchart LR
    A[上游事件摘要与边类型] --> B[逐项编码散列并排序]
    B --> C[事件摘要]
    D[含 schema 的事件正文] --> C
    C --> E[历史摘要]
    F[上一历史摘要] --> E
    E --> G[分域检查点]
    C --> G
    H[授权基准和命令摘要] --> G
    G --> I[平台 Ed25519 签名]
```

单父指针不能保存多输入，单链只承诺顺序，单独验证祖先又无法覆盖已采集却被忽略的 B。两类摘要合用时仍须独立检查业务覆盖。schema 1 与 2 共用 Canonical 二进制格式和原域，版本本身参与散列。解码按原始键值，无补字段、回填或历史重签。

在数据库已完成迁移时，可对同一 JAR 使用 `--agenttrust.verify-only=true --agenttrust.keys=/path/to/public-directory --spring.flyway.enabled=false --spring.datasource.hikari.read-only=true`。平台目录只需可信 platform.pub 和适用的历史公钥，远程搜索证据还需独立指定 agenttrust.search.keys。写接口返回 403。verify-only 是应用层开关，实际部署还应配合只读数据库角色。脚本在临时目录验证此流程。

## Phase 6 复用与见证

签名字节、域、密钥规则与持久化结构不变。普通重建在每次重算签名消息后，可复用同一验签器先前核实的连续前缀，见 [ADR 0017](../adr/0017-incremental-verification.md)。独立见证进程及检查点导出走全量对照。库外代文件的 SHA-256 摘要链用于核对相邻版本，不额外签署数据库事件，保管权限见[发布器说明](ANCHOR_PUBLISHER.md)。

## Phase 8 · 拒绝观察 v1

Canonical.hash 的 rejected-attempt/v1 域绑定版本、领域、任务、根 ID 与历史摘要、尝试、已知调用者 ID 和事件摘要、角色、动作、授权 ID 与版本及事件摘要、请求摘要、阶段、原因、微秒时刻、keyId。请求使用 attempt-request/v1 和有序规范编码。PlatformKeys 按受信 keyId 验证 Ed25519。领域和根历史由已核实主链提供。缺上游只能验证摘要承诺。

## DIST-43 · 派工与返回

平台和角色用不同的 Ed25519 私钥。派工和结果分别签名 `AgentTrust/ticket/v1` 和 `AgentTrust/agent-result/v1` 加一个 LF 与原始 payload。角色只信任本地配置的平台公钥。平台只在匹配的角色目录中查找 keyId，任何角色都不能使用平台公钥作自己的身份。固定样例见 [vector.json](../../mock-agents/protocol/vector.json)。平台重建核对已签事件中的原始响应信封摘要、角色公钥摘要、派工 payload 摘要和已签业务字段。私钥不参与读取。[ADR 0029](../adr/0029-remote-search.md)
