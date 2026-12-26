# 演示与验证脚本

从仓库根目录运行。使用已有测试集群时，先设置 `export AGENT_TRUST_TEST_ONLY=1 AGENT_TRUST_DB_PORT=55432`，端口以本机配置为准。

|用途|命令|
|---|---|
|启动或停止演示|`python3 -B scripts/local-stack.py start` 或 `stop`|
|管理本机测试库|`./scripts/local-db.sh start` 或 `stop`|
|日常检查|`./scripts/check.sh`，标准采购、金额偏移和会议预约|
|提交检查|`./scripts/check.sh full`，在日常检查上增加越权、篡改、故障和并发场景|
|多级委派和独立观察|提交检查已包含一次验收。核对工作台另用 `python3 -B -m scripts.experiments.evidence --browser`，见[重建实验](../docs/experiments/README.md)|
|双站浏览器验收|`python3 -B -m scripts.integration.browser`，复用 full 的构建产物，使用临时身份和独立 schema，不停止已有的开发服务|
|双站的全部可选组合|`python3 -B -m scripts.integration.choices`，从业务端读取选项表，在独立测试栈逐项核对|
|全部场景和多轮授权|`python3 -B -m scripts.integration.scenarios60`|
|订单、并发与恢复|`python3 -B scripts/settlement-scenarios.py core` 或 `stress`|

各专项共用构建产物，先完成提交检查，再依次执行。完整的选择方法见[测试策略](../docs/testing/TEST_STRATEGY.md)。

|目录|内容|
|---|---|
|`local/`|本地进程、数据库和身份初始化|
|`integration/`|协议样例、临时栈、跨进程与升级验证。模块用 `python3 -B -m scripts.integration.模块名` 执行，Caddy 检查按[部署手册](../docs/deployment/DEPLOYMENT.md#本机演练)执行|
|`trace/`|反向追溯、授权历史、字段来源和偏移|
|`settlement/`|结论绑定、故障和实际付款副作用|
|`experiments/`|追溯重建与委派实验|
