# ADR 0003 · 追溯工作台交互

2026-12-16 采纳。沿用 React 19 Web、Vite、Bun、HeroUI v3.2.9、Tailwind CSS 4.3.5 及现有后端契约。

- 使用 HeroUI 组合组件承载输入、选择、模态框和抽屉。沿用蓝白主题，按语义设置 accent、surface、muted、danger 等变量。画布保留 React Flow，视图切换和时间线用原生按钮与 aria-pressed 表示选择。
- 时间线对应事件，画布默认按委托折叠。两者共用事件 ID。检查器分别链接违规位置和被遗漏的输入，避免将数据来源误标为责任主体。
- 桌面端允许收起任务栏，窄屏用抽屉，检查器置于画布下方。紧凑节点缩短角色标签，检查器保留完整 ID。代价是窄屏需要滚动查看长链。
- 文档服务仅在项目 .codex/config.toml 配置，免费 React 技能放在 .agents/skills/heroui-react。开发时优先看 frontend/node_modules/@heroui/react/docs，再用 MCP 核对 API。工具需要网络时不影响已安装依赖后的本地业务。未引入 Pro、令牌或全局设置。
