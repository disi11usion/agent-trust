# 平台级签名与检查点

## 编码

[Canonical.java](../../backend/src/main/java/com/agenttrust/trace/Canonical.java) 定义项目私有二进制格式 AgentTrust/1。不是 JSON 标准签名格式。按 DataOutputStream 大端编码，前置域字符串和字段列表。标签 0 到 8 依次为 null、字符串、UUID、long、int、时间、枚举、映射、列表。字符串为 UTF-8，长度用 32 位字节数。UUID 为高低两个 64 位字。时间为 epoch 秒及微秒，拒绝更高精度。枚举编码名字。列表与映射前置元素数，扁平字符串键按 Java 字符串自然序排序，集合型依赖按各引用摘要的十六进制字典序排序。拒绝浮点和未知字段类型。数据库 JSONB 的输入输出只接受字符串值，金额以整数分表示。

## 绑定与验证

以 [Evidence.java](../../backend/src/main/java/com/agenttrust/trace/Evidence.java) 的固定参数顺序为准。H 为带域的 SHA-256，结果为小写十六进制字符串。以下是简化伪代码。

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
- 全历史前缀包含该时点已记录的所有旁支。允许验证旧快照，不允许用旧报告直接付款。执行时锁任务、核对当前请求、授权和后续事件。完整旧库恢复仍可能重放，独立外部锚点尚未实现。
- 原始授权快照中的动作、预算、币种等与数据库 Grant 复核。撤销是后续可变状态，历史授权摘要保留。签名覆盖 DELEGATE 中的权限，读取以该快照为依据。policy_decisions 的决策和主因需同已签 VERDICT 对照，rule_results 明细与 first_deviation_event_id 以重新计算为准，不单独作密码学证明。

## 本地密钥

运行 scripts/init-keys.sh 用 OpenSSL 生成独立 Ed25519 密钥，文件位于根目录 .local/evidence-keys，目录限当前用户，私钥 PKCS#8、公钥 X.509 DER。keyId 是受信公钥 DER 的 SHA-256。Java [JCA 标准算法](https://docs.oracle.com/en/java/javase/25/docs/specs/security/standard-names.html)和 [Signature API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/security/Signature.html) 完成运行时签验。采用 [RFC 8032](https://www.rfc-editor.org/rfc/rfc8032.html) 定义的 Ed25519，消息为上述摘要文本。

注册表目前固定一个本地公钥，不读取数据库提供的公钥。未知 keyId、错签和密钥缺失均不能放行。脚本不会补齐残缺密钥对。若目录丢失，先恢复原备份，新生成的键无法核验旧数据。ephemeral-test 仅用于自动化测试。没有轮换服务、KMS、独立时间戳或跨域证明。
