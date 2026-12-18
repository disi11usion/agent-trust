# AgentTrust 设计技能

本项目直接使用 .agents/skills 目录。进入项目后可点名技能，也可按 [AGENTS.md](../../AGENTS.md) 中的任务类型选用。技能目录供开发工具读取，不作为运行时依赖。

- [design-taste-frontend](https://github.com/Leonxlnx/taste-skill/releases/tag/v2.6.0) 使用官方 2.6.0 精简包，SHA-256 为 `9b7262eb51a2d6c08e924ccf037743f3dc72870dd9405ddf4d73c56a29e67c02`。包内十份子指南改名 GUIDE.md，同步修改 style-catalogue.mjs 引用，避免额外注册十项技能。未启用 Claude 钩子。界面采用 dashboard 的 proof 方向，保留本项目的组件和交互语义。
- [diagram-design](https://github.com/cathrynlavery/diagram-design/tree/f2013f5efdaedc65706aaf4fecedce7687c1223e/skills/diagram-design) 使用 2.6 的技能目录及上游 MIT 许可。项目版 style-guide.md 采用本地工作台配色及系统中文字体，独立图表可用脚本做几何检查。交互图通过浏览器检查。
- [Hallmark](https://github.com/Nutlope/hallmark/tree/04977e15f3dfd6ee4b74c887dac3eb52665d6c92/skills/hallmark) 使用 2.0.0 完整技能目录及上游 MIT 许可。工作台借鉴 [Console](hallmark/references/themes/console.md) 的石墨色阶、操作与证据分色及等宽读数，沿用本地 Figtree 和中文系统字体。未安装钩子、外部生成服务或全局工具。运行 `node .agents/skills/hallmark/scripts/theme.mjs list` 查看主题。可选的 sloplint 渲染检查需要 Chrome 和 puppeteer-core，前端运行和常规回归不依赖它。
- heroui-react 沿用已有项目配置。以上第三方文件保留各自许可证及原文。更新时复核本地适配、脚本和授权范围。
