# ADR 0033 · 移除旧同步工具调用和独立数据库 Compose

2026-12-23，dev/dist。沿用 [ADR 0028](0028-short-transactions.md) 的事务边界和 [ADR 0031](0031-remote-roles.md) 的角色分工。

## 运行入口

根目录 docker-compose.yml 只负责在本机 55432 端口运行一套独立开发数据库。原生开发使用 scripts/local-db.sh，CI 直接创建 PostgreSQL 容器，两者都需要 scripts/init-db.sh。当时的多容器演练与发布都显式指定独立编排文件。现在本地使用 [Podman 清单](../../deploy/podman/)，线上控制文件位于 [host](../../deploy/host/)。移除独立入口和示例中的专用管理员变量，不删除已有卷或迁移数据。旧卷中的内容不会自动出现在原生开发库里。

## 一次性派发

旧同步入口把等待、记录和重试放在一起。采购已由 SearchRound 拆分事务，排期也已由 MeetingRound 接管。继续保留同步入口会让新代码误用同一个 writer 跨越等待阶段。

- 采购搜索和本地日历在事务内通过 prepare 逐个认领开始事件，提交后以 invokeBatch 消耗整批资格。批次沿用共同截止时间。结果按派发顺序交给领域在新事务内核验。远程日历仍走 RoleCalls。
- 删除 ScenarioRuntime 和同步 parallel。合成特殊历史的代码只放在测试目录的 ProcurementFixture。夹具可在测试事务中构造证据，不承担确认流程、派工恢复或性能基准中的真实用户请求。
- SearchRound 统一按事件号整理可比报价。远程比价、下单和付款仍先核验角色回执，再与本地路径共用证据写入逻辑。外部收款人场景保留原始输入引用，平台不会改写远程签名内容。重试取决于持久化的 RETRY 事件。使用场景相同的全新目录实例也能重现正确的尝试。
- 保留默认 local、独立 remote、历史签名和恢复路径。未更改协议、冻结证据、迁移或网关规则。

## 测试约束

原 ToolArchitectureTest 只检查已无业务调用方的 parallel。现分别精确检查 prepare 与 invokeBatch 的外部调用类，并继续限定 QueryTool.invoke 和工具类依赖。内部收集结果的方法不属于外部派发。ToolCoverageIntegrationTest 仍要求错误参数在调用工具前失败，同时验证重复认领和重复消费均失败。其余证据、故障和性能测试只更换构造历史的入口，保留原断言。
