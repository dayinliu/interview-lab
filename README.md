<div align="center">
  <img src="docs/images/cover.svg" width="100%" alt="Interview Lab — Practice. Explain. Review." />

  <h1>Interview Lab · 技术面试练习平台</h1>
  <p>从一道题开始，练习讲清原理、应对追问，再回到薄弱知识点。</p>

  <a href="LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-167867?style=flat-square" /></a>
  <img alt="Java 17" src="https://img.shields.io/badge/Java-17-c35b25?style=flat-square" />
  <img alt="Spring Boot 3.2.5" src="https://img.shields.io/badge/Spring_Boot-3.2.5-367b37?style=flat-square" />
  <img alt="Spring Cloud" src="https://img.shields.io/badge/Spring_Cloud-2023-387845?style=flat-square" />
  <img alt="MySQL 8" src="https://img.shields.io/badge/MySQL-8-2955a5?style=flat-square" />
  <img alt="Redis 7" src="https://img.shields.io/badge/Redis-7-b63e38?style=flat-square" />

  <p><a href="#preview">界面预览</a> · <a href="#start">本地体验</a> · <a href="#services">运行后端</a> · <a href="docs/02-微服务架构设计.md">架构设计</a> · <a href="CONTRIBUTING.md">参与贡献</a></p>
</div>

Interview Lab 面向准备 Java 后端和前端面试的开发者。你可以按知识点选题，先试着用自己的话作答，再对照速答、实战案例和追问检查遗漏，把薄弱题目加入复习队列。

**V2** 包含 Vue 3 用户端与管理端，以及用户、题库、学习、考试、AI 和运营服务。前端通过网关访问业务接口。仓库提供 34 道离线演示题和自动化测试样例，完整题库与生产配置单独维护。

[构建记录](https://github.com/dayinliu/interview-lab/actions) · [版本与镜像包](https://github.com/dayinliu/interview-lab/releases)

<a id="preview"></a>
## 界面预览

[![用户工作台，继续学习、今日复习、薄弱分类与学习路线](docs/images/workbench.png)](docs/images/workbench.png)

| 按岗位、分类和难度筛选 | 对照速答、案例和追问练习 |
| :---: | :---: |
| [![题库中心](docs/images/bank.png)](docs/images/bank.png) | [![题目精讲](docs/images/detail.png)](docs/images/detail.png) |
| **查看运营趋势与待办** | **编辑题解并实时预览** |
| [![运营驾驶舱](docs/images/dashboard.png)](docs/images/dashboard.png) | [![题目编辑器](docs/images/editor.png)](docs/images/editor.png) |

<a id="start"></a>
## 本地体验

[下载源码 ZIP](https://github.com/dayinliu/interview-lab/archive/refs/heads/main.zip) 并解压，双击打开 **`prototype/index.html`**。也可以通过 Git 获取源码。

~~~bash
git clone https://github.com/dayinliu/interview-lab.git
cd interview-lab
~~~

| 页面 | 可以尝试的操作 |
| --- | --- |
| 用户端 · `prototype/user.html` | 点击「游客 · 登录 → 微信扫码 → 模拟手机扫码 → 模拟手机确认登录」，再进入题库查看详细题解 |
| 管理端 · `prototype/admin.html` | 编辑题目、预览题解、模拟批量导入，在[质检工作台](docs/images/qc.png)处理问题 |

无需安装依赖。请使用模拟登录，不要输入真实凭据。详见[演示指南](prototype/README.md)。

<a id="services"></a>
## 运行完整应用

准备 JDK 17、Maven 3.9 和 Docker Compose。在项目根目录执行以下命令。仅体验界面可跳过此步骤。

```bash
cd backend
mvn -B clean package -DskipTests
cd ../deploy
cp .env.example .env
# 替换 .env 中的占位值，设置独立的数据库密码和至少 32 字节的随机 JWT_SECRET，按需设置 AI 密钥
docker compose config --quiet
docker compose up -d --build
docker compose ps
# 结束本地体验，保留数据卷
docker compose down
```

打开 [Web 前端](http://localhost:3080/) 注册账号。全新数据库没有正式题目，离线演示页可独立体验示例题。旧版使用 lab_ 前缀的本地数据卷需先备份，并手工执行 deploy/init-db.sql 创建 v2_ 库。网关默认端口为 8080。

前端开发使用 Node.js 22，在 frontend 目录运行 npm ci 和 npm run dev。提交前执行 npm run type-check、npm test、npm run build。后端完整验证使用独立的 MySQL 8.4 和 Redis 7.2，测试会重建测试数据，请勿连接业务库。参见 [CI 配置](.github/workflows/verify.yml) 中的端口、测试密码和 Maven verify 命令。

合并到 main 会执行验证。发布者在 main 历史上推送 vX.Y.Z 标签后，CI 重新验证并构建网关、六个业务服务和前端镜像，将镜像推送至 GHCR，同时附上可通过 docker load 导入的镜像包和 SHA256SUMS。发布流程不需要生产凭据。

<a id="tracing"></a>
## 分布式链路追踪与可观测性（可选启用）

默认启动与构建**零侵入**：不引入任何追踪组件、不下载 Agent，业务行为与资源占用不变。需要观察跨服务链路时，按以下方式独立启用（完整设计见 [docs/08-链路追踪设计.md](docs/08-链路追踪设计.md)）。

**1. 采集端（独立编排，不与默认 compose 共享任何资源）**

```bash
cd deploy/observability
docker compose --profile tracing up -d
# 浏览器上报验证需 OAP HTTP 回环可达时，叠加 proxy 文件：
docker compose -f docker-compose.yml -f docker-compose.proxy.yml --profile tracing up -d
```

SkyWalking OAP 10.2.0 + BanyanDB 0.8.0 + UI 10.2.0，独立项目 `il-m02-trace`、独立网络与卷；仅回环发布 `127.0.0.1:11800`（Agent gRPC）与 `127.0.0.1:18080`（UI）。版本锁定、镜像摘要、Agent 下载校验与隐私红线配置见 [deploy/observability/README.md](deploy/observability/README.md)。

**2. 七 JVM 接入（可选参数，不加即无 Agent）**

启动 jar 时追加 `-javaagent:.../skywalking-agent.jar`（9.5.0）并注入应用名 / 实例名 / 采集地址环境变量，完整命令见 [deploy/observability/README.md](deploy/observability/README.md)。

**3. 浏览器链路验证页（本地）**

[prototype/trace-lab/](prototype/trace-lab/README.md) 提供同源安全代理与验证页（浏览器侧 `browser-local`，不计入七 JVM 计数）。验证链路：

```text
浏览器（单次 fetch，SDK 注入 sw8）→ 本地代理（固定路由白名单 + 服务端注入临时测试令牌）
  → 网关 /api/exam/_trace/probe → svc-exam（Feign）→ svc-bank
    → MySQL（SELECT 1）与 Redis（GET）两个存储退出 span
segment 上报 → OAP → BanyanDB → SkyWalking UI 查询
```

代理支持 `TRACE_STRIP_SW8` 负对照（剥离 sw8 后转发，验证后端生成独立新根）；自带 `node --test` 自动化测试。

**4. 双 ID 日志关联**

响应与日志同时携带 `X-Request-Id`（32 位十六进制业务请求号，追踪关闭时依然有效）与 `swTraceId`（SkyWalking Trace ID，无追踪上下文时显示短横线）：以请求号定位网关与服务日志行，再以 swTraceId 在 UI 打开完整链路，反向亦然。

**隐私脱敏原则**：只采合成数据；禁采请求体 / 参数 / 响应体、身份头、用户标识、SQL 绑定值、Redis 实参及原始异常内容；Agent 配置已显式关闭 HTTP 参数、JDBC 绑定值与 Redis 实参采集；浏览器端 `detailMode` 关闭（span 不带自定义标签）且 CSP 限定同源。

**5. 本地真机实测摘要（`run-20261227-r2`，2026-12-27 16:19~16:25 +08:00）**

- **全链路贯通（同一 Trace `8f953e9f-7ffc-41f6-aa78-d260f04e7d7e`，31 spans）**：真实 Chrome 点击触发 `browser-local` → `gateway-service`（WebFlux + SCG）→ `svc-exam`（Tomcat + Feign）→ `svc-bank`（Tomcat + MySQL JDBC `SELECT 1` + Lettuce `GET`），全部 7 个服务注册至 OAP 10.2.0。
- **故障 / 异步 / 双 ID 日志**：`error` / `timeout`（500ms 读超时 + 独立 `exam-fallback` span） / `async`（`CallableWrapper` `CROSS_THREAD` 跨线程同 Trace）全量落库；`gateway-service`、`svc-exam`、`svc-bank` 三端 JSON 日志以同一 `X-Request-Id` 与 `swTraceId` 双向可查（关闭 Agent 后 `swTraceId` 规整为 `-`）。
- **开关对照（8 并发，10s 预热 + 30s 采样；注：网关 30 QPS Sentinel 限流保持生效）**：Agent 关闭（`ok=906`，429 限流 `198,602` / 99.55%）vs 7 JVM 全采样（`ok=906`，429 限流 `150,716` / 99.40%）；因受 30 QPS 限流封顶，有效吞吐均为 `30.2 req/s`（不代表无上限吞吐差），客户端 P95 `20.41 ms → 35.54 ms`（+15.13 ms），7 JVM 平均总 RSS `2169 MB → 2306 MB`（+137 MB，+6.32%，约 +19.6 MB/JVM）。

![SkyWalking UI 10.2.0 实测总览（run-20261227-r2 · 2026-12-27 15:52~16:22 UTC+8 · General-Root 七服务实采）](docs/images/m0-2/01-skywalking-services.png)

## 项目结构

| 目录 | 内容 |
| --- | --- |
| [prototype](prototype/) | 用户端、管理端、链路追踪验证页（trace-lab）、主题与交互检查脚本 |
| [frontend](frontend/) | Vue 3 用户端与管理端 |
| [backend/common](backend/common/) | 响应格式、鉴权组件、Redis 和服务间契约 |
| [backend/gateway](backend/gateway/) | 统一路由、身份校验、访问控制和请求追踪 |
| [backend/services](backend/services/) | 用户、题库、学习、考试、AI、运营六个业务服务 |
| [deploy](deploy/) | Docker Compose、镜像构建和数据库初始化 |

## 设计与贡献

[产品规划](docs/01-产品定位与功能矩阵.md) · [架构设计](docs/02-微服务架构设计.md) · [数据模型](docs/04-数据模型设计.md) · [API 契约](docs/05-API契约设计.md) · [题库质量标准](docs/07-题库质量标准与扩题方案.md)

欢迎提交原创题解、交互改进和服务实现。请阅读[贡献指南](CONTRIBUTING.md)和[安全报告说明](SECURITY.md)。项目采用 [MIT 许可证](LICENSE)。
