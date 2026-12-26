# 演示与验证脚本

从仓库根目录运行。使用已有测试集群时先设置 `export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432`，端口以项目本机配置为准。

|用途|命令|
|---|---|
|启动或停止演示|`python3 -B scripts/local-stack.py start` 或 `stop`|
|管理本机测试库|`./scripts/local-db.sh start` 或 `stop`|
|日常检查|`./scripts/check.sh`，标准采购、金额偏移和会议预约|
|提交检查|`./scripts/check.sh full`，再覆盖越权付款、无共同空闲时间、签名与隔离、未知任务、只读复验、故障拒付和同票并发|
|多级委派和独立观察|提交检查包含一次验收。另用 `python3 -B -m scripts.experiments.evidence --browser` 核对工作台。[统计复现](../docs/experiments/README.md)|
|双站浏览器验收|`python3 -B -m scripts.integration.browser`，复用 full 构建产物、临时身份与独立 schema，不停止本机已有的开发服务|
|双站的全部可选组合|`python3 -B -m scripts.integration.choices`，从业务端读取选项表，在独立测试栈逐项核对|
|全部场景和多轮授权|`python3 -B -m scripts.integration.scenarios60`|
|订单、并发与恢复|`python3 -B scripts/settlement-scenarios.py core` 或 `stress`|

- `local/` 管理本地进程、数据库和身份初始化。
- `integration/` 提供协议样例、临时栈、跨进程与升级验证。单独执行 Python 模块用 `python3 -B -m scripts.integration.模块名`。Caddy 检查按部署手册执行。
- `trace/` 核对反向追溯、授权、字段来源和偏移。
- `settlement/` 核对结论绑定、故障和实际付款副作用。

专项共用构建产物，先完成提交检查，再串行执行。详见[测试策略](../docs/testing/TEST_STRATEGY.md)。
