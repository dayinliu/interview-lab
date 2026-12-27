# M0-2 SkyWalking 可观测性编排（il-m02-trace）

设计依据：[docs/08-链路追踪设计.md](../../docs/08-链路追踪设计.md) §2/§4/§5。
本目录只含**本地可选编排**与 Agent 配置；默认 [deploy/docker-compose.yml](../docker-compose.yml)
不含任何追踪组件，独立运行能力不受影响。

## 目录结构

| 文件 | 作用 |
| --- | --- |
| `docker-compose.yml` | 独立编排：BanyanDB 0.8.0 + OAP 10.2.0 + UI 10.2.0，项目名 `il-m02-trace`，profile `tracing` |
| `docker-compose.proxy.yml` | 可选叠加：OAP HTTP 12800 回环发布，仅限本地代理场景（08 §2.2） |
| `skywalking/agent.config` | 六业务服务 Agent 基线（隐私红线逐项关闭） |
| `skywalking/agent.config.gateway` | 网关专用 Agent 基线（Gateway 4.x 可选插件说明） |
| `download-agent.sh` | Java Agent 9.5.0 下载 + sha512 双重校验 + 解压（`--gateway` 生成网关目录） |
| `.cache/` | 临时下载物（Agent 包/解压产物，已 gitignore；可随时删除重建） |

## 隔离保证

- 独立项目名 `il-m02-trace`，独立网络 `il-m02-trace_m02-net`、独立卷
  `il-m02-trace_m02-banyandb-data`，与默认 `lab` 项目零共享。
- 三个服务全部声明 `profiles: ["tracing"]`：裸 `docker compose up` 启动 0 个服务。
- 仅回环发布 `127.0.0.1:11800`（Agent gRPC）与 `127.0.0.1:18080`（UI）；
  BanyanDB 不发布端口；OAP 12800 默认不发布（需要时叠加 proxy 文件）。
- 内存封顶：640m + 1800m + 256m = 2.7 GiB（宿主 Docker 上限 7.34 GiB）。

## 启动 / 验证 / 清理

```bash
cd deploy/observability

# 启动（三组件按依赖链就绪：banyandb healthy → oap healthy → ui）
docker compose --profile tracing up -d

# OAP 就绪探针：GraphQL { version } 查询返回 "data" 才判 healthy
# （10.2.0 实测 /internalHealthCheck 端点未注册，见 compose 注释）

# UI:      http://127.0.0.1:18080
# 查询链:  curl -X POST http://127.0.0.1:18080/graphql \
#            -H 'Content-Type: application/json' \
#            -d '{"query":"{ services: listServices { id name } }"}'

# 清理（仅限本项目，禁止对默认 lab 项目 down -v，08 §5 停用顺序）
docker compose --profile tracing down -v
```

## Java Agent（七 JVM 本地接入）

```bash
# 1) 下载并校验（9.5.0，sha512 见脚本头注释；临时文件落本目录 .cache/，在 D 盘）
./download-agent.sh --gateway

# 2) 六业务服务：用原始目录 + 基线配置
java -javaagent:.cache/skywalking-agent/skywalking-agent.jar \
     -Dskywalking.agent.config_file=$PWD/skywalking/agent.config \
     -jar <svc>.jar
#    环境变量注入：SW_AGENT_NAME=svc-exam SW_AGENT_INSTANCE_NAME=<run-id>-exam-1
#                 SW_AGENT_COLLECTOR_BACKEND_SERVICES=127.0.0.1:11800

# 3) 网关：用网关目录（Gateway 4.x/WebFlux 6.x 可选插件已移入 plugins/）
java -javaagent:.cache/skywalking-agent-gateway/skywalking-agent.jar \
     -Dskywalking.agent.config_file=$PWD/skywalking/agent.config.gateway \
     -jar gateway.jar
```

- 默认构建与默认运行**零侵入**：不加 `-javaagent` 参数即完全无 Agent 参与。
- 追踪组件全部停止时，业务进程仅上报失败进本地有界队列丢弃，业务不受影响。

## 隐私红线（08 §4，配置层落实）

两份 agent.config 显式关闭（键名经 9.5.0 发行包逐项核对）：HTTP 参数
`plugin.tomcat/springmvc/httpclient.collect_http_params=false`、JDBC 绑定值
`plugin.jdbc.trace_sql_parameters=false`、Redis 实参
`plugin.lettuce/jedis/redisson.trace_redis_parameters=false`（bank 用 Lettuce，
插件仅记录命令名）。实际出站字段核查与无标记扫描由实测岗按设计 §4 执行。

## 已实测记录（2026-12-27，基线 114cdcb2）

- 镜像 Digest：
  - `apache/skywalking-banyandb@sha256:4d157019a08210d29186db88c73135e122f6dd6887c5bfc78ad7506f68fe53f1`
  - `apache/skywalking-oap-server@sha256:7cb3b97fae4ab096bb20862bebba093fa1d6a283dc0be6a6b8169a66e449f73e`
  - `apache/skywalking-ui@sha256:0184e60a5325b441059b229179764a9e96f7644602d74478e60a51f3f3f34229`
- OAP 10.2.0 镜像自带 `bydb.dependencies.properties`：`bydb.version=0.8`、
  `bydb.api.version=0.8`；启动日志 `BanyanDB server API version: 0.8, revision: 53b3be42`，
  无 mismatch/incompat（0 条）。
- 冷启：BanyanDB ~2s 就绪、OAP ~50s healthy（GraphQL 探针）、UI 秒级。
- 稳态内存实测：BanyanDB ~151MiB、OAP ~0.97–1.15GiB、UI ~161MiB。
- Agent sha512（官方发布值）：
  `deb782b41e6cde1e4eae94f806bb73bccb0f6bd0362c6b9f90e387a6d84bad672c34b70ca204f9e5f74899726542c76c36b2e2af05ecbcab8fff73a661a3de21`
