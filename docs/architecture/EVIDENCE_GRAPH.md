# 有类型的执行图

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

库存储方向为当前事件 → 上游，画布展示方向为上游 → 使用者。边的唯一键为任务、当前事件、关系和上游事件。同一对事件可同时存在 DATA 和 DECISION。

```mermaid
flowchart LR
    U[授权] -->|AUTHORIZATION| A[搜索 A]
    U -->|AUTHORIZATION| B[搜索 B]
    U -->|AUTHORIZATION| C[搜索 C]
    P[计划] -->|INVOCATION| A & B & C
    P -->|INVOCATION| D[比价]
    A -->|DECISION + DATA| D
    C -->|DECISION| D
    D -->|DATA| R[下单申请]
    B -.未被采用.-> X[旁支扫描]
```

此图折叠了委托的内部事件。INVOCATION 与 parentEventId 一致，AUTHORIZATION 指向确认事实，DATA 是直接数据来源，DECISION 是参与比较的输入集。RETRY_OF、REPLAN_OF 单独说明尝试或计划关系。首版委托为一层，搜索角色与付款角色互不授予权限。

插入边用组合外键隔离任务，用触发器要求根相同、上游序号严格较小且版本相同。唯一跨空版本入口为 AUTHORIZE 指向 ROOT。读取时重新检查顺序。每条边严格下降足以排除环，出现反向边时报告 CYCLE_OR_FORWARD_EDGE，不把重复 Agent 名称视为循环。单独更新节点突破边触发器的风险由读取时重验与签名检查覆盖。

Side = Full − Ancestors。因果图包含所有类型的上游边。RETRY_OF 指向的失败记录可能属于祖先，但不会被当作有效 DECISION 报价。重规划保留旧计划，废弃的搜索分支可出现在差集中。

2026-12-17 起，新重规划同时写 REPLAN_OF → 旧计划和 DATA → 触发失败，因而触发失败进入祖先集合。旧签名保留，缺少 DATA 时仅凭顺序无法断定触发者。两种关系均已在 V2 定义。
