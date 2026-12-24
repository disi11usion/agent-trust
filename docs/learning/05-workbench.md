# 05 · 从一份报告定位两个不同事件

## 业务问题

商户 B 的 459 元报价被遗漏。检查器需要让用户分别找到“谁遗漏了报价”和“遗漏的是哪份报价”。前者来自 finding.eventId，后者在 OMITTED_QUOTE 中由 expected 指向报价事件。工作台用当前任务事件索引解析这两个 ID，普通金额仍展示为预期值与实际值，不能用金额相同推导血缘。

## 代码路线

- [DraftFields](../../frontend/src/features/setup/DraftFields.tsx) 用 RadioGroup、TextField 和 InputGroup 控制任务条件。只接受正整数元的模板，授权内容由用户确认。[FlowPreview](../../frontend/src/features/setup/FlowPreview.tsx) 将当前配置映射为标明未执行的交互示意。选择节点只改变本地说明，不发起写请求。
- [useWorkbench](../../frontend/src/app/useWorkbench.ts) 通过 TanStack Query 请求任务和图。[useTraceSelection](../../frontend/src/app/useTraceSelection.ts) 重建时调用 POST /api/events/{id}/reconstruct，执行付款使用独立接口。切换任务或申请时清空上一份报告。
- [graph](../../frontend/src/lib/graph.ts) 按后端报告投影图并分层。切换因果子图时同时移除集合外的节点和悬空边。[Canvas](../../frontend/src/features/trace/Canvas.tsx) 渲染节点，[FlowEdges](../../frontend/src/features/trace/FlowEdges.tsx) 将长边从外侧绕行。复杂图仍需平移缩放。
- [Inspector](../../frontend/src/features/trace/Inspector.tsx) 使用 Map 将 ID 映射到事件。沿金额来源逆向点选时，[Timeline](../../frontend/src/features/trace/Timeline.tsx) 将所选事件滚动到可见区域。输入输出、签名摘要可按需展开。
- [Shell](../../frontend/src/app/Shell.tsx) 在窄屏使用 Drawer，在桌面使用独立任务栏。HeroUI 的 Select 用 value 和 onChange 管理选择，交互测试定位 option，避免假设底层是原生 select。

持久化和事务边界保持在后端。TraceService.review 从 PostgreSQL 一致快照读证据，CriticalGateway.enter 独立做执行前核验。前端不新增 SQL 或修改判定。

## 复现与思考

新建三家比价，选择“遗漏 B 低价旁支”。重建后依次点击“首次偏移”和“遗漏的报价”，观察 ComparisonAgent 和 SearchAgent-B。切换因果图检查旁支消失。按 [测试策略](../testing/TEST_STRATEGY.md) 运行，检查完整前缀、七跳金额、外部污染和键盘定位。旧请求不含后续裁决事件，检查器通过 execution 单独显示核对结果。

**为什么签名通过仍可能拒绝？** 签名验证平台采集过的内容，业务完备性还要对照授权要求的商户集合。重建报告分别给出结果，界面不能用一个绿色标记代替全部判断。

**为何手机上仍保留时间线？** 折叠可以提高图的可读性，但一次委托内有多个事件。时间线保留逐事件入口，用户可以直接核对失败、重试和返回。移动端验证使用 Chrome 模拟触屏，尚未覆盖真机和屏幕阅读器。

## 从排期反查

选三位参会人，正常排期后点击开始。血缘投影保留实际 DATA 与 DECISION，三个 CalendarAgent 的原始输入均可点选。切换任务或刷新会清空当前核验结论，历史栏仅提示待核验。选择无共同空闲时段，观察 FAILURE 和 NOT_REQUESTED。选择遗漏日程，对照支持证据中的决策与未采用旁支。

## UI-15 · 从预览到证据图

本机设计技能（`.agents/skills`，不入库）中的 Taste 提供并排展示编辑内容和影响的布局，Diagram Design 提供分层、分支汇合、分离连接点和正交走线规则。预览图用原生按钮和 SVG，执行图沿用 React Flow。两者共享视觉约定，数据来源分离。

运行后，同一对节点可以同时存在调用、数据和决策关系。model.layout 为同一对节点保留所有关系类型，概览优先以数据关系着色。检查单一关系时先在 project 中按类型投影，再布局。查看字段时由后端提供来源和核验状态，界面只负责选择和高亮。点击证据导航可返回对应区域。

练习时先从仅查询切换到会议排期，观察网关重新出现。再从遗漏报价的实际决策跳转到未采用的 INGEST，观察对应旁支和检查器中的原始字段。概览中的一条线不能代替完整依赖清单。

## UI-16 · 一份报告，两套主题

[Shell](../../frontend/src/app/Shell.tsx) 只切换根元素的 data-theme。首屏绘制前 [index.html](../../frontend/index.html) 读取本地偏好，存储不可用时回退到浅色。主题切换不重建任务、不发送业务请求，也不改变当前证据选择。

[主题变量](../../frontend/src/tokens.css) 将琥珀色用于石墨主题下的主要操作，冷蓝用于系统证据。红色拒绝和黄色虚线旁支仍配文字。React Flow 内部的 light 类可能覆盖 HeroUI 变量，画布显式继承工作台颜色。验证时在同一个遗漏报价任务中切换主题，比较当前节点、历史裁决和连线，只有表现应当变化。

## UI-17 · 选中状态与核验结果

在蓝白浅色主题中，先选“遗漏 B 低价旁支”，再点“首次偏移”。蓝色外圈告诉你正在看哪个节点，红色边框指出首次偏移，黄色虚线标出未采用的旁支。旁支本身不等于违规，是否缺少必要输入要看检查器的核验结果。

对照 [样式](../../frontend/src/style.css) 和 [检查器](../../frontend/src/features/trace/Inspector.tsx)。历史裁决只有通过核验才设置 `data-decision`。ALLOW 显示绿色，REQUIRE_APPROVAL 显示黄色，DENY 显示红色。任务栏的待执行和待核验保留中性色。练习时切换到“合理就行”，观察完整性检查全部通过时，购买仍需人工确认。

## REFACTOR-18 · 如何识别错配的报告

从 [错配测试](../../frontend/e2e/workbench.spec.ts) 的最后一个用例入手。两次预订可以有相同的参会人和时间。把第一次的报告放进第二次响应，观察当前任务仍显示“预订待核验”。刷新后重新重建，才会展示对应预订。对照 [matchesReview](../../frontend/src/lib/model.ts) 的三个比较项，想一想为什么仅比较请求文字不足以确定事件。

[Verdict](../../frontend/src/features/trace/Verdict.tsx) 负责核验结论，[ParameterPaths](../../frontend/src/features/trace/ParameterPaths.tsx) 按事件与字段追溯来源，[EventDetail](../../frontend/src/features/trace/EventDetail.tsx) 展示单次输入输出和直接依赖。三者通过同一份事件索引跳转。后端排期可对照 [SchedulingEvidence](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingEvidence.java) 核对所有应到日程，再读 [SchedulingLineage](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingLineage.java) 追溯实际用了哪些日程。两者的差集可以解释遗漏。

## UI-61 · 结论从哪里来

[outcome](../../frontend/src/lib/outcome.ts) 按固定顺序判断。证据不可信最先，回执不符其次，然后才是已执行、等待回执、运行状态和评估结果。顺序反过来，就可能在损坏的证据上显示“已付款”。[reasons](../../frontend/src/lib/reasons.ts) 只负责翻译，原始代码始终保留在旁边。

**编排方报告完成，为什么不显示成功？** RUN_END 是编排方自己的说法。只有平台核验过执行方签名回执，状态才是 EXECUTED。没有回执也不能写成“没有执行”，商户可能已经执行，只是回执还没送到。

**付款按钮何时出现？** 付款申请评估为 ALLOW、授权未撤销、尚无付款回执，并且没有不符的回执。点击后平台重新核验并签发 60 秒凭证，浏览器把原始字节交给编排方，最后由商户执行。

练习时选“外部收款方”。先读顶部结论，再点“首次偏移”，然后点检查器里的收款方，追到不可信的外部输入。订单仍然存在，因为偏移发生在下单之后。

## UI-67 · 案例页怎样读证据

[story](../../frontend/src/protocol/story.ts) 把事件变成一步一步的句子，[telling](../../frontend/src/protocol/telling.ts) 只负责模拟场景的措辞。没有对应句子的事件显示原始动作名，不补写推测。比价“用了哪几家的报价”取自事件的 `used`，漏用的 B 家因此会露出来。

**三方都一致，为什么结果仍可能不理想？** [Completeness](../../frontend/src/protocol/Completeness.tsx) 核对登记、结果和确认，只能说明每次调用都有交代。未引用、已签名的失败和外部文字另外列出，不算缺口，也不改变调用链追溯结论。

**两种说法分别在哪里算？** 调用链追溯结论来自后端的 `assessment`，[words](../../frontend/src/protocol/words.ts) 只翻译原因码。演示判断由 [demo](../../frontend/src/protocol/demo.ts) 在浏览器里读报价得出。删除 demo.ts 后工作台仍能运行，只是显示原始名称。

**字段来源怎么追？** [trace](../../frontend/src/protocol/trace.ts) 沿 `lineage.sources` 往回走。遇到多个来源汇合，例如两份日程算出一个时段，就把它们并列显示，不挑一条冒充唯一路径。

**深色主题里图上的字为什么曾经看不见？** React Flow 给自己的容器加了 `light` 类，HeroUI 会因此在图内重设颜色变量。[trace.css](../../frontend/src/protocol/trace.css) 让这些变量继承页面的值。

练习时运行“漏用一份报价”和“有一家没报价”，对比第三步：前者是未引用，后者是已签名的失败，两者都没有缺口。再运行“收款方被调包”，在第四步看收款方在哪一步第一次改变。最后到“追溯规则”页同时打开两个问题，观察排在前面的那个决定原因。
