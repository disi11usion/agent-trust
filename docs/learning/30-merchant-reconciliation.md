# 30 · 一笔报价如何留下两份独立证据

按[运行指南](../../mock-agents/README.md)构建后，执行 `python3 -B scripts/search-test.py`。脚本使用临时日志、一次性密钥和项目测试库，结束时释放临时进程。

1. 看 merchant/src/catalog.rs 和 protocol/src/merchant.rs。商户确认票据后为同一尝试签发一次回执。修改价格或状态都会改变响应摘要。搜索进程只能转交商户回执，再用自己的密钥签结果。
2. 看 MerchantReceipt.check。测试中继让 B 改价并重新签名。搜索签名仍成立，但价格不符合原商户回执，出现 MERCHANT_CONTENT。用 B 自己的密钥伪造商户回执得到 MERCHANT_INVALID。两种情况都不能完成订单。
3. 看 merchant/src/journal.rs。用同一份票据请求两次，重启商户后再请求一次，回执字节不变，计数变成 3。搜索服务对相同派工的缓存命中可能根本不访问商户，所以次数只代表商户实际收到的合法查询。
4. 看 MerchantReconciliation.compare。测试平台另外签一份只交给商户的派工，出现 PLATFORM_MISSING。让同一商户暂时使用全新的空日志，原三份派工出现 MERCHANT_MISSING。恢复原文件后再次比较，原结论应恢复。两次读取之间没有修订平台历史。
5. 商户停机时对账返回 502。仅公钥重建已有证据仍能成功。去掉商户公钥，保留三个角色的公钥，再读同一报告，此时应为 INVALID。

最后想一想，如果商户与搜索角色一起报告虚假价格，或者商户从自己的清单隐藏某次调用，平台缺少第三方观察，无法单靠这两组签名保证真实性与完整性。
