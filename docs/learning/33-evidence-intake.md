# 33 · 两份签名如何还原一次采购

先读 [ADR 0039](../adr/0039-evidence-intake.md)。实验只用本机 PostgreSQL 的 agent_trust_test 和临时密钥。已有项目测试集群时在根目录执行下列命令。

```sh
AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=IntakeTest,IntakeRejectionTest,IntakeVectorTest,IntakeBurstTest,IntakeSearchTest,IntakeStructureTest test)
```

## 先从下单申请倒查

1. 在测试源码中看 ExternalFixture 创建 ROOT、AUTHORIZE，PurchaseDriver 用临时角色密钥发 6 次登记、6 份结果、6 份收到确认和一次结束。没有写订单或付款的步骤。
2. 在 IntakeTest.complete 中看金额路径。SearchAgent-A 上报价格 45000 分，商户回执绑定商品、价格、尝试和凭证。平台按模拟规则加 4000 分运费、减 400 分优惠，得到 48600 分。依次检查 INGEST、搜索 RETURN、比价 DECISION、比价 RETURN 和 EXEC_REQ。
3. 对照 missingBAndDrift 的两条链。漏用 B 时，登记仍提供三条报价，但比价结果只声明使用 A 和 C。QuoteComparison 在签名完整的历史里找到 B，报告 DECISION_INPUT:B 及 OMITTED_QUOTE。转交时把 B 的 49800 分改成 1 分，登记仍然写入，PARAMETER_DRIFT 定位到 DELEGATE 的 issuer。参数偏移与授权范围分别判断。
4. 试读 allGapsAreReported。ACK 可以在结果之前到达。CallEvidence 按尝试编号配对，把 ACK 中的摘要与平台实际收到的结果信封摘要比较。摘要相符为 MATCHED，缺确认、缺结果、摘要不同、到期两者都缺分别为 UNCONFIRMED、UNREPORTED、MISMATCH、UNKNOWN。ACK 不能证明报价正确。
5. bothOrdersAndReverification 在原信封后增加一个空格，再从库里重建。载荷仍能解码，但原始信封摘要与事件里签过的值不同，缓存命中也不能使复验通过。

## 从入口检查事务

EvidenceListener 在读取完整正文后才调用 IntakeService。IntakeProtocol 只从外壳取密钥编号，用本地公钥和独立消息类型验签，再绑定载荷。登记引用必须属于同一任务，结果只能使用登记中提供的引用。锁定任务后重新核验已有链、授权和原文，短事务提交后才返回凭证或收据。noConnectionWhileWaitingForBody 故意暂扣最后一个字节，检查连接池活跃数为零。

保持 internal 为默认。external 暂时没有面向用户的任务创建入口。这里的 RUN_END 只是编排方声明，无法替代结论、付款或商户执行回执。

## 复审实验

- 在 IntakeBurstTest 中，32 个任务先各自完成计划，随后用屏障同时放行 96 个询价。旧测试只有任务之间并发，单任务 A、B、C 依次发送，不能暴露名额耗尽。另用 64 条套接字只送部分正文，其中一条每 100 毫秒补一个字节。观察总期限如何释放名额，以及等待期间连接池活跃数。
- 在 IntakeSearchTest 中，先比较“合理就行”、仅查询和预算 400 元。三者都不能拿到可执行的下单凭证。只有第一种能提出待确认申请。再比较显式重试和无关联重复调用。前者可在成功后补齐原查询缺口，后者依旧缺少证据。原调用不会变成成功。
- 无货与无报价都要核对商户签名，回执摘要的状态不同，价格均为零。试读 onlyMerchantCanReportCatalogFailure，观察缺失、坏签名、转用和改状态如何分别被拒绝并留证。
- IntakeStructureTest 在内存副本上分别改动受理字段、移除提供或使用的边。它单独调用领域检查和原文复验，避免只测到最外层平台摘要不匹配。具体字段清单见 [ADR 0039](../adr/0039-evidence-intake.md#schema-3-结构化检查逐项核对)。
