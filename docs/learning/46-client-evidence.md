# 46 · 从回执追到一次业务端确认

先打开执行回执，找 executionBinding 绑定的结论，再从调用登记的 mandateId 定位实际凭证。一次付款申请可能多次确认。只有被票据实际引用的那次才是本次执行的直接依据。

在授权上下文查看 userAction。CLIENT_SIGNED 表示平台保存了业务端签名确认。PLATFORM_RECORDED 表示仅平台记录，不能用今天的密钥为旧记录补签。SUPERSEDED 表示扩大授权时平台自动撤销旧版，下一事件的确认摘要必须匹配。

沿源码阅读 apps/business/sign.ts、ClientKeys、ClientProtocol、ClientAudit 和 AuthorizationHistory。运行 `python3 -B -m scripts.integration.client_messages`，观察 8 个请求如何共用一个结果。再观察删除原件后的 422。若数据库读失败，平台返回 503，无法据此推断证据已经损坏。两种情况下都不能继续执行。

业务端通过 /api 取得会话，追溯台通过 /trace-api 使用查看摘要。试着在独立浏览器上下文打开同一回执。没有查看凭据时应提示先进入业务端，另一个所有者只能得到找不到事件的提示。浏览器路由使用 /app 和 /trace，旧的 /workbench 链接保留任务号、事件号与字段选择。
