# 从公开案例到可信重建

1. 打开[案例模板](../../deploy/site/index.html)和 [当前工作台](../../frontend/src/app/Workbench.tsx)。旧版通过网址预选场景。提交、确认和模拟付款分别由访客触发。
2. 顺着 [Caddyfile](../../deploy/host/Caddyfile)、[DemoGuard](../../backend/src/main/java/com/agenttrust/web/DemoGuard.java) 和 OwnerCookie 观察来源校验、流量约束、浏览器持有者三者的职责。客户端发送的地址头应被 Caddy 覆盖。
3. 运行[本机演练](../deployment/DEMO.md)。正常路径首次显示付款尚未执行。旧版曾用 ALLOW 和 DENY 说明演示判断。当前协议 60 中，错选报价和未引用结果不直接改变平台结论，按[当前阅读路线](45-postgres-reconstruction.md)检查原件和授权。
4. 查看 [DemoRetentionRepository](../../backend/src/main/java/com/agenttrust/persistence/DemoRetentionRepository.java)。任务锁使清理跳过在途操作，关系表按外键顺序在同一事务删除。对比小表顺序扫描与 [V10](../../backend/src/main/resources/db/migration/V10__task_expiry_index.sql) 支持的有序扫描。
5. 加密恢复演练比较公私钥和已签事件计数。计数相等不能证明数据完全一致，完整保证仍需在恢复环境使用原始公钥核验报告。不能在生产库伪造过期时间。
