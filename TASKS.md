# 任务

## 待办

- 扩展独立适配程序的互操作，定义观察覆盖范围的审计方法。
- 在接近 256 条事件的任务上，分别测量冷启动和多用户负载。现有结果只覆盖单个热缓存任务。

本期使用单机模拟环境。真实模型、真实支付和主动发现智能体暂不接入。

## 已完成

|编号|交付内容|查阅|
|---|---|---|
|MAINT-94|精简文档，删去旧字段视图，合并重复的浏览器流程，补充 Apache-2.0 许可|[验收记录](docs/testing/TEST_RECORDS.md) · [许可](LICENSE)|
|EVID-93|重复派单、比价签收和未确认的调用|[演示指南](docs/DEMO_GUIDE.md)|
|EVID-88 至 92|历史判定回放、受限委派、输入证据、执行资格及重建对照|[0071](docs/adr/0071-evidence-replay.md) · [实验](docs/experiments/README.md)|
|EVID-86、UI-87|教学与实际订单分开，按字段查来源|[0070](docs/adr/0070-evidence-only-workspace.md) · [0064](docs/adr/0064-trace-workspace.md)|
|EVID-81 至 85|链头缓存、核验错误、公钥退役、契约换版和状态语义|[信任模型](docs/architecture/TRUST_MODEL.md) · [状态](docs/protocol/TRACE_REPORT.md#授权执行与对账状态)|
|EVID-76 至 80|拆分两站，发布演示首页和工作台，核对必要转交及历史授权|[应用](docs/architecture/APPLICATIONS.md) · [发布记录](docs/deployment/RELEASES.md)|
|EVID-74、75|划分 JDBC 职责和测试范围|[0059](docs/adr/0059-jdbc-boundaries.md) · [0060](docs/adr/0060-test-scope.md)|
|EVID-68 至 73|反向追溯、执行依据、字段依赖、历史授权和首次偏移|[追溯报告](docs/protocol/TRACE_REPORT.md)|
|EVID-61 至 63、65 至 67|自描述协议 v60、签名登记、旧协议退役和代码整理|[协议](docs/protocol/SELF_DESCRIPTION.md) · [迁移](docs/architecture/DATABASE_DESIGN.md#不可逆的迁移)|

逐项决定见 [ADR 索引](docs/adr/README.md)。复现命令见[测试策略](docs/testing/TEST_STRATEGY.md)。
