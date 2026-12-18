# 01 · 从一笔 486 元的订单读懂 AgentTrust

> 本篇记录 Day 0 的工程基线。V2 后端和工作台已落地，现状见 [02](02-evidence.md)、[03](03-reconstruction.md) 和 [04](04-gateway.md)。

## 1. 先确定需要证明的事实

用户允许花 500 元买一把机械键盘。搜索结果报 486 元，订单锁定 486 元，付款时变成了 489 元。即使 Agent 每次调用都成功，付款仍偏离了已经锁定的订单。可以从以下三个角度核查这笔付款。

|问题|可信来源|这个例子中能得出的结论|
|---|---|---|
|发生了什么|平台记录的事件、时间线和技术诊断|找到订单与付款尝试的先后关系|
|谁允许做什么|用户确认版本和运行时委托|购买权有 500 元上限，Agent 没有改价权|
|实际动作是否一致|规则比对授权、订单与候选命令|付款第一次出现 +300 分偏差，应拒绝|

Day 0 先建立能检验上述模型的存储和运行环境。根目录 AGENTS.md 约束后续协作。Java 25 与 PostgreSQL 19 复用本机安装，Wrapper 固定构建工具，避免依赖开发者系统 Maven 的不同版本。项目私有数据目录让迁移试验与其他项目隔离。Docker 暂时不可用也能验证真实 SQL。

## 2. 从 main 到第一次 HTTP 请求

先阅读 [AgentTrustApplication](../../backend/src/main/java/com/agenttrust/AgentTrustApplication.java) 和 [application.yml](../../backend/src/main/resources/application.yml)。

```java
@SpringBootApplication
public class AgentTrustApplication {
    public static void main(String[] args) {
        SpringApplication.run(AgentTrustApplication.class, args);
    }
}
```

入口在 com.agenttrust 根包。Spring Boot 创建应用上下文，扫描子包，并依赖类路径、属性和已有 Bean 选择自动配置。容器负责创建和连接依赖，这就是 IoC。starter-jdbc 与数据源属性让容器提供 HikariDataSource 和 JDBC 基础设施。[JdbcClient 自动配置](https://docs.spring.io/spring-boot/reference/data/sql.html)复用这些 Bean，无需重复声明配置类。项目只用 [Flyway 初始化](https://docs.spring.io/spring-boot/how-to/data-initialization.html)，不会同时执行另一套建表脚本。

启动时先看日志中的 Database、Validated、Migrating 或 up to date，最后看 Started。如果数据库连不上，Flyway 无法初始化，应用启动失败。这样避免服务接受请求后才发现表缺失。健康检查可验证已启动实例的状态，无法替代迁移历史核查。

**当前真实请求**　GET /actuator/health 进入嵌入式 Tomcat，经 MVC 映射交给 Actuator 健康端点，聚合包括数据源在内的健康贡献，再按 show-details 配置裁剪响应。该路径没有自写业务 Controller，也没有手写 JdbcClient 查询。测试通过容器注入 JdbcClient，单独核对当前数据库和迁移历史。

**异常路径**　测试类里的 FailureEndpoint.fail() 抛出 IllegalStateException，MVC 异常解析器调用 [ApiExceptionHandler.unexpectedFailure](../../backend/src/main/java/com/agenttrust/shared/ApiExceptionHandler.java)，记录服务端异常，对外返回通用 ProblemDetail。继承 ResponseEntityExceptionHandler 保留标准 MVC 错误语义。测试分别检查 404 与 500。不要把预期业务拒绝当作未知异常抛出。

## 3. 目标业务如何穿过模块

以下是下一阶段的代码路线，当前没有采购 HTTP 接口。设原文为“帮我购买一把价格不超过 500 元的机械键盘”。

1. Task 保存原文和运行时用户，Intent 提取候选。用户看见“购买、机械键盘、1 把、50000 分、CNY、最多一次”后确认，Authorization 将版本与任务归属一起写入。
2. Orchestrator 为本次运行创建 attemptId，按角色派发权限。Search 的结果可以传给 Comparison，付款权限必须由可信委托链另行授予。每一步由编排器记录输入输出摘要及父事件。
3. Order 提交候选，网关验证后才锁价。Payment 提交 48900 分时，网关读出订单 48600 分，规则将偏差关联到付款尝试，保存 DENY。Agent 无法直接调用台账。
4. 当付款恰为 48600 分且其他约束通过，网关向执行器传递验证后的不可变命令。数据库只允许一个任务产生一笔成功台账。用户从回执关联决策、证据、版本和原始请求。

这条路径中的核心取舍是集中信任和本地事务。将来跨管理域需要可验证的身份和证据。当前数据库所有者有改写历史的能力。

## 4. 读表时先找无法混用的键

打开 [V1](../../backend/src/main/resources/db/migration/V1__create_procurement_schema.sql)。tasks 存原文，user_intents 存候选版本，authorizations 存用户确认，delegations 存每一跳权限。execution_events 存事实，orders 存锁价，policy_decisions 存判断，mock_payments 存实际副作用。

```sql
FOREIGN KEY (task_id, parent_event_id) REFERENCES execution_events(task_id, id)
```

如果只引用事件 id，任务 B 就能引用任务 A 中存在的事件。组合外键要求父事件也属于 B。外键仍无法说明父事件是必经步骤，也无法证明链根合法，所以验证器要沿父链检查顺序、缺失、授权版本与执行主体。可运行[执行计划练习](../database/DATABASE_DESIGN.md)观察递归如何逐跳取父。

台账也使用组合外键，同时匹配订单、收款方、金额和币种，并要求 PAY / ALLOW 的决策。好处是即使应用漏掉部分校验，部分非法写入也会失败。代价是更宽的唯一索引和额外写入开销。只有服务端知道授权是否被撤销以及决策是否真正针对该笔命令。

## 5. JDBC、事务与并发实验

阅读 [BackendIntegrationTest](../../backend/src/test/java/com/agenttrust/BackendIntegrationTest.java) 的 validatesMigrationOnDedicatedPostgresDatabase。

```java
assertThat(jdbc.sql("""
        SELECT success FROM flyway_schema_history WHERE version = :version
        """).param("version", "1").query(Boolean.class).single()).isTrue();
```

命名参数由 Spring 转换并绑定到预编译语句。single() 要求恰好一行。参数只能绑定值，动态排序字段需经白名单选择。写入测试通过 @Transactional 由测试框架在用例结束时回滚。随机端口 HTTP 请求在服务器线程执行，不共享测试线程的事务。

业务服务将使用 [Spring 声明式事务](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/annotations.html)。默认代理在外部调用进入 Bean 时开启或加入事务，正常返回提交，未处理运行时异常通常触发回滚。同类内部直接调用不会经过代理。若用运行时异常表示 DENY，同一事务的拒绝记录可能消失，因此需要正常提交拒绝结果。测试事务与未来网关的生产事务职责不同。

PostgreSQL MVCC 让普通读取看到可见版本。在 READ COMMITTED 下两个事务可能都看到“尚未付款”。锁不存在的付款行不能序列化首次插入。应锁已存在的任务行，按相同顺序协调撤销与付款，再读授权、锁价和台账，唯一约束作最终保护。响应丢失后仍需比对幂等键和命令，返回已提交的回执。

**动手验证**　在 backend 运行 `./mvnw -Dtest=BackendIntegrationTest,DatabaseConstraintsTest verify`，对照 [order.sql](../../backend/src/test/resources/order.sql) 阅读 ledgerRejectsMismatchOrDeniedDecision。四组参数覆盖金额上浮、下调、改商户和错误决策。SQLSTATE 23503 表示外键拒绝。ledgerRejectsSecondPaymentEvenWithNewKey 检查第二次写入触发唯一冲突。两个顺序写入无法验证并发下所有请求都能正确返回。

## 6. 思考题与阅读路线

**为什么不用日志复原授权？** 日志可能采样、丢失，且业务参数出现不等于用户同意。授权要有可信主体、版本和范围，事件必须能引用它。

**为什么不直接让模型判断 489 元是否合理？** 模型可辅助理解“合理”，锁价是否相等可以精确计算。安全规则需要稳定、可复现、能指出差异来源的结果。

**虚拟线程能解决并发付款吗？** 它能降低大量阻塞等待时的平台线程占用，不能增加数据库连接数或建立互斥。当前连接池上限 10，后续 32 路独立连接测试必须调大测试池，并用数据库后端 PID 验证连接独立性。当前没有启用虚拟线程。

**从哪里继续？** 依次读 pom.xml、入口和配置、V1、异常处理、测试与夹具，再读[验证协议](../architecture/INTENT_VERIFICATION.md)。下一步先实现任务、意图和授权，接着接入编排与事件、网关和并发测试，最后把已落库的真实事实映射到工作台。优先优化授权边界、数据一致性和失败恢复，再评估采样、模型和性能。
