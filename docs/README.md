# 文档目录

第一次接触项目，先读[项目说明](../README.md)，再按[演示指南](DEMO_GUIDE.md)走一遍。之后按需要查阅：

|想做什么|看哪里|
|---|---|
|单独运行平台，接入智能体，修改平台代码|[平台说明](../backend/README.md)|
|了解系统怎样划分，从哪里读源码|[系统架构](architecture/SYSTEM_ARCHITECTURE.md)|
|了解业务端和追溯台|[业务端与追溯台](architecture/APPLICATIONS.md)|
|知道平台能证明什么、不能证明什么|[信任模型](architecture/TRUST_MODEL.md)|
|接入智能体或执行方|[协议](protocol/SELF_DESCRIPTION.md)|
|读懂一份追溯报告|[事件追溯报告](protocol/TRACE_REPORT.md)|
|查表结构、迁移和查询计划|[数据库设计](architecture/DATABASE_DESIGN.md)|
|改完代码后选择测试|[测试策略](testing/TEST_STRATEGY.md)|
|查每轮改动的实测结果|[验收记录](testing/TEST_RECORDS.md)|
|看追溯方法的对比数据|[重建实验](experiments/README.md)|
|在本机演练部署，备份和恢复|[部署与演练](deployment/DEPLOYMENT.md)|
|管理线上更新|[自动更新](deployment/AUTO_UPDATE.md)|
|配置防回滚锚点|[历史锚点发布器](deployment/ANCHOR_PUBLISHER.md)|
|查已上线的版本和回退边界|[发布记录](deployment/RELEASES.md)|
|了解某个设计为什么这样选|[架构决定](adr/README.md)|

## 怎样维护

- 正式文档描述现在的行为，不按任务编号追加段落。行为改变时，直接改写对应章节。
- 设计理由写入 ADR，实测数字写入验收记录，上线过程写入发布记录。
- 待办和完成情况写在 [TASKS](../TASKS.md)，开发约定写在 [AGENTS](../AGENTS.md)。
