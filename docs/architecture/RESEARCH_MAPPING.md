# 研究映射与差距评审（历史实验）

> 以下方法、类名、命令和指标记录 5fa9218 当时的实验，已由 [ADR 0006](../adr/0006-trace-first.md) 取代。当前实现见[学习路线](../learning/README.md)。

2026-12-17 核对论文 PDF 方法章节、GenAI 主分支及本项目 main 的 7edc2d1。实验均为本地模拟采购，论文的模型排名、实验结论与数据集指标不外推到本项目。

|理论或规范|基线已有|当时缺口|增量与优先级|
|---|---|---|---|
|前缀可执行性|事件状态机、委托和报价来源|缺少按业务调用的独立状态|P0 记录三维状态、首次错误及恢复|
|副作用评估|签名裁决、锁价和唯一台账|缺少从查询目标到数据库行的联合检查|P0 独立核对目标、尝试与结果|
|异常假设|规则原因与首次偏移|相关角色容易被当作源头|P0 先验证再沿真实边定位|
|成功轨迹|有类型的 DAG|随机 ID 和并行顺序干扰比较|P1 对照同类成功样本的特征多重集|
|GenAI|业务上下文、虚拟线程|无诊断跨度或传播验证|P1 独立且可关闭的追踪|

## 方法怎样落地

|原文与位置|原始方法|借鉴内容|实际代码|未实现与局限|
|---|---|---|---|---|
|[Prefix Executability](https://arxiv.org/pdf/2610.40444) §2、附录 C.1|逐调用验证工具模式、状态和数据，式 1～10 对首错深度做生存统计|区分无效前缀和有效请求的工具失败|PrefixAnalysis.analyze，测试源 OfflineEvaluation.prefixes|本地调用粒度包含计划与比价，无法还原未采集调用。空轨迹排除，未实现论文的无工具占位动作或计划预检器|
|[Task Success Is Not Enough](https://arxiv.org/pdf/2610.34167) §2、图 1|按任务的授权集合与目标条件，从工具写入重放终态，检查授权外写入|目标、越权企图和实际写入分列|SideEffectAudit.reconcile 直接查订单和本地付款台账|未运行 SABench 的邮件、工单、日历基准，未模拟跨系统连锁损失。拦截的尝试单独计数|
|[Tracing Agentic Failure from the Flow of Success](https://arxiv.org/pdf/2607.12747) §3～4|OAT 以成功轨迹做单类学习，用神经受控微分方程和门控控制路径表达演化并给步骤打分|以成功样本为参照观察偏离|TrajectoryBaseline.normalize、compare 和 delta|只比较离散特征，不训练、不推断概率。后续按任务分层留出独立测试集，先比较频率和 n-gram，再考虑表示学习与 Neural CDE|
|[VerifyMAS](https://arxiv.org/pdf/2605.17467) 方法、图 2|对轨迹与假设做蕴含、中立或矛盾判断，在成立的错误类型下定位 Agent，使用假设数据进行监督微调|先判断异常事实，再寻源|Attribution.verify、supported、path|采购规则与边的确定性判断，未微调验证器，不识别开放域协作意图。缺少来源时不推测主观过错|

[OpenTelemetry 对照与版本](OPENTELEMETRY.md) · [实现与复杂度](TRAJECTORY_ANALYSIS.md) · [实测](../testing/TEST_STRATEGY.md)
