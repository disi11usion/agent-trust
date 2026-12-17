# 可信采集与重建任务

起点 dev 5fa9218。基线已在项目测试库验证，Maven 80、Vitest 3、Chrome 10、三 JVM 通过。Chrome 有 ResizeObserver 通知，主包有体积提示。

|编号|交付与验收|状态|
|---|---|---|
|FOCUS-01|[审查矩阵](docs/architecture/REVIEW.md)、依赖梳理、基线|完成|
|FOCUS-02|撤下评分与诊断 API，迁移恢复与台账安全断言|完成|
|COLLECT-03|调用边界、版本化输入、工具失败、隔离与旧签名|完成|
|RECON-04|统一快照、采购检查分离、字段多跳与前缀隔离|完成|
|UI-05|检查器、可信前缀、金额及污染来源导航|完成|
|QA-06|真库、重启、并发、Chrome、性能、文档|完成|
|DOMAIN-07|ActionDomain 接口、采购实现、通用并行调用（[ADR 0007](docs/adr/0007-action-domain.md)）|完成|
|DOMAIN-08|网关 Executor、V4 领域中立意图与授权、第二个领域 scheduling-v1 及其 HTTP 与工作台（[ADR 0008](docs/adr/0008-domain-neutral-gateway.md)）|完成，[实测](docs/testing/TEST_STRATEGY.md#阶段-3--领域中立网关与第二个领域2026-12-17)|

延续 AUTH-001、PAY-001、CRYPTO-002 的锁、幂等和历史证明。未提交调用的崩溃恢复和外部防回滚锚点留在[路线图](ROADMAP.md)。

[最终验收](docs/testing/TEST_STRATEGY.md)通过后端 92 项、前端 5 项、Chrome 10 项，含旧 JAR 兼容和独立公钥重建。开发库未升级，远端 CI 结果另查。演示见[指南](docs/DEMO_GUIDE.md)，学习从[源码路线](docs/learning/README.md)开始。

按 Git 基线和工作树同口径统计行数，含注释和空行。后端主 Java 27 文件 2577 行 → 25 文件 2373 行。frontend/src（含 CSS 和单测）11 文件 3415 行 → 10 文件 3224 行。后端测试 1388 → 1437 行，浏览器测试 257 → 259 行。Maven、Bun 依赖与锁文件未变。数据库仅新增 Flyway V3。
