# trace-lab · 浏览器链路追踪验证页与同源安全代理（M0-2 本地实验）

设计依据：[docs/08-链路追踪设计.md](../../docs/08-链路追踪设计.md) §3（一次浏览器请求如何验收）/ §4（日志、故障和数据保护）。

本目录是**本地实验入口**，不属于离线交互演示：它需要本地代理、已启用 `tracing` profile 的采集编排，以及带 Agent 运行的七 JVM。默认启动与构建不包含本目录的任何运行时行为。

## 组成

| 文件 | 作用 |
| --- | --- |
| `index.html` | 验证页。严格 CSP（`default-src 'self'; connect-src 'self'`，无内联脚本/样式） |
| `app.js` | 上报观察器（先装）→ `ClientMonitor.register`（先于任何 fetch）→ 单次探针 fetch + 脱敏回执 |
| `style.css` | 独立样式（本地 Token，与演示原型 `tokens.css` 分离） |
| `proxy-server.mjs` | 同源本地安全代理：固定路由白名单、sw8 校验、身份头剥除/注入、上报转发（仅 Node 20 内置模块） |
| `proxy-server.test.mjs` | 代理自动化测试（`node --test`，内置 mock Gateway 与 mock OAP，零外部依赖） |
| `vendor/` | `skywalking-client-js@1.0.0` 本地锁定副本 + Apache-2.0 LICENSE/NOTICE + 锁定记录（见 `vendor/VENDOR.md`） |

SDK 注册配置（固定值）：`service='browser-local'`（不计入七 JVM 计数）、`serviceVersion='m02-local-1'`（固定构建号）、`pagePath='/trace-lab'`、`collector=同源 origin`、`traceTimeInterval=2000`；`useFmp / enableSPA / jsErrors / apiErrors / resourceErrors / autoTracePerf / useWebVitals / detailMode / traceSDKInternal` 全部关闭。`detailMode=false` 使 span 不携带自定义标签；`traceSDKInternal=false` 使 SDK 自身上报不生成 span、不注入 sw8——验证页上报不递归。

## 前置条件（全部本地）

1. 采集编排已启动（独立项目 `il-m02-trace`）：
   ```bash
   cd deploy/observability
   docker compose --profile tracing up -d
   # 浏览器上报需要 OAP HTTP 可达：叠加回环代理文件（08 §2.2）
   docker compose -f docker-compose.yml -f docker-compose.proxy.yml --profile tracing up -d
   ```
2. 七 JVM 带 Agent 运行（含 `trace-lab` profile 与探针开关），网关在 `127.0.0.1:8080` 可达。非 `normal` 场景需 fault-enabled（见后端 trace-lab 说明）。
3. 本目录已存在 `vendor/skywalking-client-js-1.0.0.js`（如缺失，按 `vendor/VENDOR.md` 从锁定来源重建并核对 SHA256）。

## 启动本地代理

```bash
cd prototype/trace-lab

# Windows PowerShell 示例（值仅为本地临时测试令牌，缺失则探针返回 503，代理绝不硬编码）
$env:TRACE_PROXY_PORT="18088"; $env:TRACE_GATEWAY_URL="http://127.0.0.1:8080"; $env:TRACE_OAP_URL="http://127.0.0.1:12800"
$env:TRACE_PROBE_JWT="<本地 trace-lab profile 临时测试 Token>"; node proxy-server.mjs
```

| 环境变量 | 默认 | 说明 |
| --- | --- | --- |
| `TRACE_PROXY_PORT` | `18088` | 代理监听端口（仅绑定 `127.0.0.1`） |
| `TRACE_GATEWAY_URL` | `http://127.0.0.1:8080` | 探针转发目标（仅允许回环地址） |
| `TRACE_OAP_URL` | `http://127.0.0.1:12800` | 浏览器上报转发目标（仅允许回环地址） |
| `TRACE_PROBE_JWT` | 无 | 服务端注入探针 `Authorization` 的本地临时测试令牌；**缺失 → 探针 503 拒止转发**；代理不回显其值 |
| `TRACE_STRIP_SW8` / `--strip-sw8` | 关 | **负对照**：剥离 `sw8` 后转发（验证后端生成独立新根） |

## 一次验证（对应 AC3）

1. 打开代理首页 `http://127.0.0.1:18088/`（页面自身经代理白名单提供，CSP 生效）。
2. 选择场景（normal / error / timeout / async）→ 点击「发起探针请求（单次 fetch）」。
3. 读取脱敏回执：HTTP 状态、业务 `code`、`X-Request-Id`、包络 `traceId`、浏览器是否携带 sw8、代理是否实际转发 sw8。页面**不**显示任何令牌、SQL、返回值。
4. 等「segment 上报状态」变为 `已上报（HTTP 2xx）`（上报周期 2 s，观察窗 8 s）。
5. 到 SkyWalking UI（`http://127.0.0.1:18080`）按该时间窗查询 `browser-local`：一次点击贯穿 browser-local → gateway-service → svc-exam → svc-bank → MySQL（SELECT 1）与 Redis（GET m02:probe:sentinel）两个存储退出 span，逐跳 refs 与 sw8 v3 头比对（判定标准见设计 §3，实测摘要与截图见根目录 `README.md`）。

**负对照**：`TRACE_STRIP_SW8=true` 重启代理后重复一次——回执显示「转发 sw8：否（负对照生效）」，UI 中出现与浏览器无关的后端新根 Trace，即断链对照生效。

## 代理安全设计（对应 AC7 的本地部分）

- 仅监听 `127.0.0.1`；校验 `Host`（仅回环）与 `Origin`（同源，或无 Origin 的同源 GET）；拒绝跨域、GraphQL、任意路径转发与调试接口。
- 路由白名单仅三类：固定静态资源（`/`、`/index.html`、`/app.js`、`/style.css`、`/vendor/*.js`，含路径穿越防护）；精确探针 `GET /api/exam/_trace/probe?scenario=<normal|error|timeout|async>`；精确上报 `POST /v3/segments`。
- 探针转发前：剥除浏览器发来的 `Authorization`、`Cookie`、`X-Forwarded-*`；校验 `sw8`（重复/畸形/超长一律 400，单值 ≤1024、8 段、版本 1）；注入服务端 `Authorization: Bearer <TRACE_PROBE_JWT>`。追踪头不参与身份判定。
- 上报转发前：校验 JSON 结构、`service === 'browser-local'`、span 操作名白名单（仅 `/trace-lab`）、标签键白名单（仅 `http.method` / `url`，url 必须指向探针路径）——detailMode 关闭时 SDK 本就不发送标签。
- 请求体 ≤64KB；每 IP 每分钟全局限 120 次、探针限 30 次；上游响应回传封顶 1MB；日志只记「有/无」布尔位，绝不记录 sw8、JWT 或任何头值。
- **SDK 1.0.0 已知行为**：`enableSPA=false` 时 SDK 仍会发一次 `POST /browser/perfData`（空载荷）与页面关闭时 `POST /browser/perfData/resources`。由于 perf 相关开关已全部关闭，代理按白名单拒绝（403），浏览器控制台对应一条失败日志属预期，不影响验证链。

## 测试

```bash
cd prototype/trace-lab
node --test proxy-server.test.mjs
```

覆盖：合法探针转发（sw8 透传、伪造身份头剥除、服务端 JWT 注入）、`TRACE_STRIP_SW8` 负对照、畸形/重复/超长 sw8 拒止、非法 scenario 拒止、缺失 JWT 拒止（503）、跨域/非本地 Host/GraphQL/任意路径拒止、`/v3/segments` 合法放行（对象与数组形态）与非法 service/操作名/敏感标签/超大包体拒止、SDK 其余路径拒绝、频率限制、上游不可达 502、vendor SHA256 完整性。

## 隐私与边界

- 页面与代理全程不接触、不保存、不显示任何 JWT/Cookie；测试令牌仅经环境变量在代理进程内存中出现。
- 只使用合成数据；探针返回固定状态与现有响应包络，不记录返回值。
- 本目录文件不含真实监控截图与性能数据；公开实测截图与摘要已收录至根目录 `README.md` 与 `docs/images/m0-2/`。
