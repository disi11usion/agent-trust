# 21 · 为什么旧签名也必须比较？

先读 Evidence.checkpoint 与 EvidenceVerifier.check。在数据库只替换第二条记录的 signature，所有 historyHash 都可以保持原值。只比较末尾摘要就会漏检。VerifiedPrefixes 保存的是已核实的消息、密钥标识和签名。热读仍重算正文与边，遇到第一处不同就重新验完余下部分。

运行 IncrementalVerificationTest，观察同一张图两次读取、再提交付款的验签次数。再读 IncrementalCostTest，比较冷读、重复读和追加三个事件的时间。最后思考一份曾经真实的短历史。每条签名都正确，仍可能缺少最近的付款结果。这个问题要交给独立保管的检查点。
