# 05 · 从一份报告定位两个不同事件

## 业务问题

商户 B 的 459 元报价被遗漏。检查器需要让用户分别找到“谁遗漏了报价”和“遗漏的是哪份报价”。前者来自 finding.eventId，后者在 OMITTED_QUOTE 中由 expected 指向报价事件。工作台用当前任务事件索引解析这两个 ID，普通金额仍展示为预期值与实际值，不能用金额相同推导血缘。

## 代码路线

- [Setup](../../frontend/src/features/setup/Setup.tsx) 用 RadioGroup、TextField 和 InputGroup 控制任务条件。只接受正整数元的模板，授权内容由用户确认。键盘插图为装饰，已从辅助技术中隐藏。
- [Workbench](../../frontend/src/app/Workbench.tsx) 通过 TanStack Query 请求任务和图。重建调用 POST /api/events/{id}/reconstruct，执行付款使用独立接口。切换任务或申请时清空上一份报告。
- [model](../../frontend/src/lib/model.ts) 按后端报告投影图。切换因果子图时同时移除集合外的节点和悬空边。[Canvas](../../frontend/src/features/trace/Canvas.tsx) 按层布局，长边从外侧绕行。复杂图仍需平移缩放。
- [Inspector](../../frontend/src/features/trace/Inspector.tsx) 使用 Map 将 ID 映射到事件。沿金额来源逆向点选时，[Timeline](../../frontend/src/features/trace/Timeline.tsx) 将所选事件滚动到可见区域。输入输出、签名摘要可按需展开。
- [Shell](../../frontend/src/app/Shell.tsx) 在窄屏使用 Drawer，在桌面使用独立任务栏。HeroUI 的 Select 用 value 和 onChange 管理选择，交互测试定位 option，避免假设底层是原生 select。

持久化和事务边界保持在后端。TraceService.review 从 PostgreSQL 一致快照读证据，CriticalGateway.enter 独立做执行前核验。前端不新增 SQL 或修改判定。

## 复现与思考

新建三家比价，选择“遗漏 B 低价旁支”。重建后依次点击“首次偏移”和“遗漏的报价”，观察 ComparisonAgent 和 SearchAgent-B。切换因果图检查旁支消失。按 [测试策略](../testing/TEST_STRATEGY.md) 运行，检查完整前缀、七跳金额、外部污染和键盘定位。旧请求不含后续裁决事件，检查器通过 execution 单独显示核对结果。

**为什么签名通过仍可能拒绝？** 签名验证平台采集过的内容，业务完备性还要对照授权要求的商户集合。重建报告分别给出结果，界面不能用一个绿色标记代替全部判断。

**为何手机上仍保留时间线？** 折叠可以提高图的可读性，但一次委托内有多个事件。时间线保留逐事件入口，用户可以直接核对失败、重试和返回。移动端验证使用 Chrome 模拟触屏，尚未覆盖真机和屏幕阅读器。
