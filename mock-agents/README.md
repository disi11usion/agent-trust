# 本机独立智能体、模拟商户与日历

平台默认使用 `agenttrust.search.mode=local`。切换到 `remote` 后，三个搜索进程分别代表 A、B、C，用平台派工单访问同一个独立的 Rust 模拟商户。另有七个独立进程处理比价、规划、下单提议、付款提议、排期、预订提议和模拟日历。平台仍负责所有授权、证据、网关与数据库操作。只有本地模拟数据适用于此配置。

## EVID-58 模拟商户执行

沿用下方独立编排的角色配置，增加有独立密钥和公钥固定目录的 PaymentAgent。编排方设置 PAYMENT_AGENT_PORT、MERCHANT_PORT，商户同时设置 EVIDENCE_PORT 和绝对路径 MERCHANT_LEDGER。该文件单进程独占，必须与 MERCHANT_JOURNAL 及其压缩临时文件分开。只使用本地模拟数据。启动会验证旧记录并向平台重发签名回执，不能随意删除、替换文件或换掉验签公钥。

商户 POST /v1/execute 收到登记凭证后自行查结论，落盘后上报。PENDING 表示已执行、待补报，不得据此重复付款。START 或 APPROVE 运行可完成订单并提出付款申请，用户另行确认的 PAYMENT 凭证仍通过 POST /v1/runs 提交。见[复现命令](../docs/testing/TEST_STRATEGY.md#evid-58)。强退测试专用的 fault-injection 构建输出到 target/faults，正常构建不启用。

## EVID-57 独立采购编排

仅用于本机回环演练。独立编排止于下单申请，既不付款也不连接数据库。编排进程只拿自己的 PKCS#8 DER 私钥和公钥集合。按 [ADR 0040](../docs/adr/0040-external-procurement.md) 配置平台，保留以下 internal 启动方式。

- 商户仍用原密钥、读取凭据和日志，新增 `POST /v1/catalog`。搜索、规划、比价、下单进程增加 `EVIDENCE_PORT` 后开放 `POST /v1/calls`。平台接收结果并签发收据后才交付，旧查询接口无法读取这些结果。
- 在 `AGENT_PINS` 下，按角色建目录，每个 SPKI DER 公钥文件名为其 SHA-256 小写十六进制摘要加 `.pub`。需要 Orchestrator、SearchAgent-A/B/C 各自的目录、ComparisonAgent、PlannerAgent 和 OrderAgent。各角色、平台不可共用密钥。
- 运行 `target/release/orchestrator` 需要 `ORCHESTRATOR_PORT`、`EVIDENCE_PORT`、`AGENT_BASE_PORT`、`AGENT_PRIVATE`、`PLATFORM_PUBLIC`、`AGENT_PINS`、`RUN_DIR`。三个搜索端口依次为基准、+1、+2，比价、规划、下单为 +5、+6、+7。使用独立且持久的本地目录保存已使用凭证编号，重启复用该目录，不自动续跑。空标记文件只保存编号，没有自动清理。
- `GET /healthz` 检查存活。将平台返回的 mandate 解码后原样提交到 `POST /v1/runs`。有效凭证首次和重复提交均返回 202，表示受理，实际结果查平台证据。请求无须 Cookie。

## 单机容器

运行 `python3 -B deploy/local.py start` 和 `python3 -B deploy/local.py stop` 可单独管理项目演练栈。构建机用 `python3 -B deploy/build.py --linux amd64` 或 `python3 -B deploy/build.py --linux arm64` 生成静态 Linux 程序。本地通过 Podman 原生 [Pod 模板](../deploy/podman/agent.yaml) 启动。AGENT_NETWORK=compose 是现有程序选择容器网络与内部服务名的开关，无需运行 Compose。不要在宿主机直接设置此变量。以下原生运行命令仍仅监听回环地址。

## 自动验收

在仓库根目录执行。需要 Rustup、OpenSSL、Java 25 和本机项目 PostgreSQL。工具链固定为 Rust 1.100.1。

```sh
./scripts/local-db.sh start
(cd mock-agents && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test && cargo build --release --locked)
(cd backend && ./mvnw spotless:apply verify)
python3 -B scripts/remote-load-test.py
python3 -B scripts/search-test.py
python3 -B scripts/roles-test.py
python3 -B scripts/payment-recovery-test.py
```

脚本使用 agent_trust_test 中独立的临时 schema、临时密钥和回环端口。它会终止自己启动的测试 JVM、搜索进程与商户进程，模拟响应丢失和平台重启，结束时回收测试资源。B 的回环中继仅用于测试注入。输出的 RSS 是采样瞬间的驻留内存。

## 手动运行远程演示

先按主 README 准备本地开发环境和平台密钥。第一次使用时在仓库根目录为三个角色分别生成一对密钥，私钥留在本地。以下命令遇到已有目录会停止，不覆盖旧密钥。

```sh
(
  set -eu
  umask 077
  mkdir .local/search-private
  mkdir .local/search-public
  for role in SearchAgent-A SearchAgent-B SearchAgent-C; do
    dir=.local/search-public/$role
    mkdir "$dir"
    openssl genpkey -algorithm ED25519 -outform DER -out ".local/search-private/$role.pk8"
    openssl pkey -inform DER -in ".local/search-private/$role.pk8" -pubout -outform DER -out "$dir/current.der"
    id=$(openssl dgst -sha256 -r "$dir/current.der" | cut -d ' ' -f 1)
    mv "$dir/current.der" "$dir/$id.pub"
  done
)
```

从 DIST-43 升级时沿用上述搜索密钥。首次增加商户时，在仓库根执行下列命令。商户公钥与三个角色和平台公钥都必须不同。reader 文件只给商户和平台读取，不交给搜索进程。

```sh
(
  set -eu
  umask 077
  mkdir .local/merchant
  mkdir .local/search-public/Merchant
  openssl genpkey -algorithm ED25519 -outform DER -out .local/merchant/signing.pk8
  openssl pkey -inform DER -in .local/merchant/signing.pk8 -pubout -outform DER -out .local/merchant/public.der
  id=$(openssl dgst -sha256 -r .local/merchant/public.der | cut -d ' ' -f 1)
  mv .local/merchant/public.der ".local/search-public/Merchant/$id.pub"
  openssl rand -hex 32 > .local/merchant/reader
)
```

DIST-45 新增七个独立身份。新安装和从 DIST-44 升级都需要为这些角色各生成一次密钥。保留已有角色及商户密钥。

```sh
(
  set -eu
  umask 077
  for role in ComparisonAgent PlannerAgent OrderAgent PaymentAgent SchedulerAgent BookingAgent CalendarAgent; do
    dir=.local/search-public/$role
    test ! -e ".local/search-private/$role.pk8"
    mkdir "$dir"
    openssl genpkey -algorithm ED25519 -outform DER -out ".local/search-private/$role.pk8"
    openssl pkey -inform DER -in ".local/search-private/$role.pk8" -pubout -outform DER -out "$dir/current.der"
    id=$(openssl dgst -sha256 -r "$dir/current.der" | cut -d ' ' -f 1)
    mv "$dir/current.der" "$dir/$id.pub"
  done
)
```

在单独终端启动商户。重启时使用同一把密钥和同一份日志，不能同时运行两个写入者。不要手动编辑日志或用新密钥覆盖旧密钥。

```sh
env -i MERCHANT_PORT=19084 MERCHANT_PRIVATE=.local/merchant/signing.pk8 PLATFORM_PUBLIC=.local/evidence-keys/platform.pub MERCHANT_READER_FILE=.local/merchant/reader MERCHANT_JOURNAL=.local/merchant/calls.jsonl ./mock-agents/target/release/merchant
```

在另外三个终端中各自执行一条命令。每个进程只需本角色的 PKCS#8 DER 私钥和平台 X.509 DER 公钥。不要把角色公钥放进平台的 trusted 目录。

```sh
env -i MERCHANT_PORT=19084 AGENT_ID=SearchAgent-A AGENT_PORT=19081 PLATFORM_PUBLIC=.local/evidence-keys/platform.pub AGENT_PRIVATE=.local/search-private/SearchAgent-A.pk8 ./mock-agents/target/release/agent
env -i MERCHANT_PORT=19084 AGENT_ID=SearchAgent-B AGENT_PORT=19082 PLATFORM_PUBLIC=.local/evidence-keys/platform.pub AGENT_PRIVATE=.local/search-private/SearchAgent-B.pk8 ./mock-agents/target/release/agent
env -i MERCHANT_PORT=19084 AGENT_ID=SearchAgent-C AGENT_PORT=19083 PLATFORM_PUBLIC=.local/evidence-keys/platform.pub AGENT_PRIVATE=.local/search-private/SearchAgent-C.pk8 ./mock-agents/target/release/agent
```

在七个独立终端中分别启动下表对应角色。以比价为例，把 role 和 port 替换为同一行的值。日历进程为每位参会人单独验票和签署响应，不需要商户地址或数据库连接。

|role|默认 port|相对 A|
|---|---:|---:|
|ComparisonAgent|19086|+5|
|PlannerAgent|19087|+6|
|OrderAgent|19088|+7|
|PaymentAgent|19089|+8|
|SchedulerAgent|19090|+9|
|BookingAgent|19091|+10|
|CalendarAgent|19092|+11|

```sh
role=ComparisonAgent
port=19086
env -i AGENT_ID="$role" AGENT_PORT="$port" PLATFORM_PUBLIC=.local/evidence-keys/platform.pub AGENT_PRIVATE=".local/search-private/$role.pk8" ./mock-agents/target/release/agent
```

启动平台，再按原方式启动工作台。各终端用 Ctrl+C 退出。

```sh
(cd backend && java -jar target/agent-trust-0.1.0-SNAPSHOT.jar --agenttrust.search.mode=remote --agenttrust.merchant.port=19084 --agenttrust.merchant.reader=../.local/merchant/reader)
```

可通过 `agenttrust.search.base-port` 指定 A 端口，B 和 C 顺延。通过 `agenttrust.search.keys` 指向按角色分目录的公钥集合，默认从 backend 解析 `../.local/search-public`。换钥时保留历史公钥。仅公钥重建时也需提供角色公钥，但无需启动智能体。保留原模式恢复未完成派工，避免切换目录或模式影响历史核验。

所有智能体接口只监听 127.0.0.1。健康时 GET /healthz 返回 ok。角色结果保留至派工到期后 10 分钟，超时或进程退出后可能无法查回。POST /v1/dispatch 接收已签派工。GET /v1/attempts/{attemptId} 查询当前进程的原始签名结果。只适用于受控主机，不应暴露到公网。详见 [ADR 0029](../docs/adr/0029-remote-search.md)。

## 只读对账

商户的 POST /v1/quotes 接收原始已签派工单。GET /v1/calls/{taskId} 仅在回环接口提供，要求独立读取凭据和请求随机数。平台从自己的配置加载凭据，持有者只需在原会话中访问 `GET /api/tasks/{id}/reconciliation`。返回值中的 entries 按尝试列出 MATCH、PLATFORM_MISSING、MERCHANT_MISSING 或 CONTENT_MISMATCH，以及商户实际次数 merchantCount。未配置读取凭据时不可对账，离线报告验签不需要该凭据。

商户日志按签名时间保留至少 24 小时。写失败时 /healthz 返回 503，维护循环会退出。重启恢复末尾残行前会输出 WARN 并保留完整副本，核查后单独处置。中间损坏或验签失败须排查原文件和密钥，勿直接清空日志。详见 [ADR 0038](../docs/adr/0038-remote-capacity.md)。对账不修复证据，也无法发现智能体与商户串通或商户自己隐瞒的调用。详见 [ADR 0030](../docs/adr/0030-merchant-reconciliation.md)。
