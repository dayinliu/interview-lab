#!/usr/bin/env node
/* ============================================================
   prototype/trace-lab/proxy-server.mjs —— 浏览器链路验证·同源本地安全代理
   设计依据：docs/08-链路追踪设计.md §3（验证页与代理边界）/ §4（隐私红线）
   运行时依赖：仅 Node 20 内置模块，零第三方包。
   职责：
     1) 固定静态资源（/ 、/index.html 、/app.js 、/style.css 、/vendor/*）
     2) 精确探针转发 GET /api/exam/_trace/probe?scenario=<白名单枚举>
        —— 校验/拒止 sw8（畸形/超长/重复 400）；支持 TRACE_STRIP_SW8 负对照；
           剥除浏览器 Authorization/Cookie/X-Forwarded-*；服务端注入 TRACE_PROBE_JWT
     3) 精确浏览器上报转发 POST /v3/segments（校验 service/操作名/标签白名单）
   边界：仅监听 127.0.0.1；Host/Origin/方法/包体大小/频率限制；
        拒绝跨域、GraphQL、任意路径转发与调试接口；SDK 其余上报路径（/browser/perfData
        等）按白名单拒绝（perf 相关开关已全部关闭，见 trace-lab/README.md）。
   安全红线：绝不回显或记录 sw8 / JWT 的值，日志只记“有/无”布尔位。
   ============================================================ */
'use strict';

import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

/* ---------------- 白名单与限额 ---------------- */
export const LIMITS = {
  MAX_BODY_BYTES: 64 * 1024,        // 请求体上限（探针无体；上报包体）
  MAX_RESPONSE_BYTES: 1024 * 1024,  // 上游响应回传上限
  SW8_MAX_LENGTH: 1024,             // 单值 sw8 长度上限
  SEGMENT_MAX_ITEMS: 64,            // 单次上报 segment 数组长度上限
  RATE_WINDOW_MS: 60_000,           // 频率窗口
  RATE_MAX_REQUESTS: 120,           // 每 IP 全局：请求数 / 窗口
  RATE_MAX_PROBE: 30,               // 每 IP 探针：请求数 / 窗口
  UPSTREAM_TIMEOUT_MS: 15_000,
};
const SCENARIOS = ['normal', 'error', 'timeout', 'async'];
const SDK_PATHS = { SEGMENTS: '/v3/segments' };
/* SDK 1.0.0 其余上报路径：perf 已关闭（autoTracePerf:false）→ 一律拒绝（设计 §3：
   仅放行三类精确路由）。命中时返回 403，浏览器控制台一条上报失败日志属预期。 */
const SDK_REJECT_PATHS = new Set([
  '/v3/segment', '/v3/channels', '/v3/logging', '/v3/management',
  '/browser/errorLog', '/browser/errorLogs', '/browser/perfData',
  '/browser/perfData/webVitals', '/browser/perfData/webInteractions', '/browser/perfData/resources',
]);
const SPAN_OP_WHITELIST = new Set(['/trace-lab']);
const SPAN_TAG_WHITELIST = new Set(['http.method', 'url']);
const SPAN_TAG_URL_PREFIX = '/api/exam/_trace/probe';
const SW8_PART_RE = /^[A-Za-z0-9+/=]+$/;
const STATIC_FILES = [
  { route: '/', file: 'index.html', type: 'text/html; charset=utf-8', csp: true },
  { route: '/index.html', file: 'index.html', type: 'text/html; charset=utf-8', csp: true },
  { route: '/app.js', file: 'app.js', type: 'text/javascript; charset=utf-8', csp: false },
  { route: '/style.css', file: 'style.css', type: 'text/css; charset=utf-8', csp: false },
];
const CSP_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'";

/* ---------------- 配置解析 ---------------- */
export function resolveOptions(opts = {}) {
  const env = opts.env || process.env;
  const argv = opts.argv || process.argv.slice(2);
  const o = {
    host: '127.0.0.1',
    port: opts.port != null ? opts.port : Number(env.TRACE_PROXY_PORT || 18088),
    gatewayUrl: opts.gatewayUrl || env.TRACE_GATEWAY_URL || 'http://127.0.0.1:8080',
    oapUrl: opts.oapUrl || env.TRACE_OAP_URL || 'http://127.0.0.1:12800',
    jwt: opts.jwt != null ? opts.jwt : (env.TRACE_PROBE_JWT || ''),
    stripSw8: opts.stripSw8 != null ? opts.stripSw8 : (env.TRACE_STRIP_SW8 === 'true' || argv.includes('--strip-sw8')),
    staticRoot: opts.staticRoot || __dirname,
    rateMaxRequests: opts.rateMaxRequests != null ? opts.rateMaxRequests : LIMITS.RATE_MAX_REQUESTS,
    rateMaxProbe: opts.rateMaxProbe != null ? opts.rateMaxProbe : LIMITS.RATE_MAX_PROBE,
  };
  for (const [k, u] of [['gatewayUrl', o.gatewayUrl], ['oapUrl', o.oapUrl]]) {
    const p = new URL(u);
    if (p.protocol !== 'http:' || !/^127\.0\.0\.1$/.test(p.hostname)) {
      throw new Error(`${k} 必须是 http://127.0.0.1:<port>（本地回环），当前：${u}`);
    }
  }
  if (o.port < 0 || o.port > 65535 || Number.isNaN(o.port)) throw new Error('端口非法');
  return o;
}

/* ---------------- sw8 校验（8 段、版本 1、Base64/数字字符集、单值、长度上限） ---------------- */
export function extractSw8Values(rawHeaders) {
  const values = [];
  for (let i = 0; i < rawHeaders.length; i += 2) {
    if (String(rawHeaders[i]).toLowerCase() === 'sw8') values.push(String(rawHeaders[i + 1]));
  }
  return values;
}
export function isValidSw8(v) {
  if (typeof v !== 'string' || v.length === 0 || v.length > LIMITS.SW8_MAX_LENGTH) return false;
  const parts = v.split('-');
  if (parts.length !== 8) return false;
  if (parts[0] !== '1') return false;
  return parts.every((p) => p.length > 0 && SW8_PART_RE.test(p));
}

/* ---------------- 频率限制（每 IP 每窗口滑动计数） ---------------- */
function rateCheck(rateMap, ip, kind, maxPerWindow, now) {
  if (rateMap.size > 1024) {
    for (const [k, v] of rateMap) {
      if (!v.length || now - v[v.length - 1] > LIMITS.RATE_WINDOW_MS) rateMap.delete(k);
    }
  }
  const key = ip + '|' + kind;
  let arr = rateMap.get(key);
  if (!arr) { arr = []; rateMap.set(key, arr); }
  while (arr.length && now - arr[0] > LIMITS.RATE_WINDOW_MS) arr.shift();
  if (arr.length >= maxPerWindow) return false;
  arr.push(now);
  return true;
}

/* ---------------- 上游转发 ---------------- */
function forwardToUpstream(opts, res, { url, method, headers, body, onInfo }) {
  const target = new URL(url);
  let finished = false;
  const upstream = http.request(target, {
    method,
    headers: Object.assign({ connection: 'close' }, headers),
    timeout: LIMITS.UPSTREAM_TIMEOUT_MS,
  }, (ures) => {
    let size = 0;
    const chunks = [];
    ures.on('data', (c) => {
      if (finished) return;
      size += c.length;
      if (size <= LIMITS.MAX_RESPONSE_BYTES) {
        chunks.push(c);
      } else {
        finished = true;
        upstream.destroy();
        if (!res.headersSent) sendJson(res, { error: 'upstream response too large' }, 502);
        else res.end();
      }
    });
    ures.on('error', (e) => {
      if (finished) return;
      finished = true;
      log(opts, `上游响应流异常 ${target.host}${target.pathname} → ${e.message}`);
      if (!res.headersSent) sendJson(res, { error: 'upstream response stream error' }, 502);
      else res.end();
    });
    ures.on('end', () => {
      if (finished) return;
      finished = true;
      if (onInfo) onInfo(ures);
      res.statusCode = ures.statusCode || 502;
      const ct = ures.headers['content-type'];
      if (ct) res.setHeader('Content-Type', ct);
      const buf = Buffer.concat(chunks);
      res.setHeader('Content-Length', buf.length);
      res.end(buf);
    });
  });
  res.on('close', () => {
    if (!finished && !res.writableEnded) {
      finished = true;
      upstream.destroy();
    }
  });
  upstream.on('timeout', () => { upstream.destroy(new Error('upstream timeout')); });
  upstream.on('error', (e) => {
    if (finished) return;
    finished = true;
    log(opts, `上游失败 ${target.host}${target.pathname} → ${e.message}`);
    if (!res.headersSent) { res.statusCode = 502; sendJson(res, { error: 'upstream unreachable: ' + target.host }); }
    else res.end();
  });
  if (body) upstream.write(body);
  upstream.end();
  return upstream;
}

function sendJson(res, obj, status) {
  if (status) res.statusCode = status;
  const buf = Buffer.from(JSON.stringify(obj));
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Content-Length', buf.length);
  res.end(buf);
}

function log(opts, line) {
  if (!opts.quiet) console.log('[trace-lab-proxy] ' + new Date().toISOString() + ' ' + line);
}

/* ---------------- 读请求体（带 64KB 上限） ---------------- */
function readBody(req, res, cb) {
  let size = 0;
  const chunks = [];
  let done = false;
  const fail = (status, msg) => {
    if (done) return;
    done = true;
    req.removeAllListeners('data'); req.removeAllListeners('end');
    if (status === 413) {
      res.setHeader('Connection', 'close');
      req.resume();
    }
    sendJson(res, { error: msg }, status);
  };
  req.on('data', (c) => {
    size += c.length;
    if (size > LIMITS.MAX_BODY_BYTES) { fail(413, 'request body exceeds 64KB limit'); return; }
    chunks.push(c);
  });
  req.on('end', () => { if (!done) { done = true; cb(Buffer.concat(chunks)); } });
  req.on('error', () => fail(400, 'request stream error'));
}

/* ---------------- 路由处理器 ---------------- */
function serveStatic(opts, res, pathname, method) {
  const def = STATIC_FILES.find((f) => f.route === pathname);
  let filePath, ctype, withCsp;
  if (def) { filePath = path.join(opts.staticRoot, def.file); ctype = def.type; withCsp = def.csp; }
  else if (pathname.startsWith('/vendor/')) {
    let decoded;
    try { decoded = decodeURIComponent(pathname); } catch { return sendJson(res, { error: 'bad path encoding' }, 400); }
    if (decoded.includes('..') || decoded.includes('\0')) return sendJson(res, { error: 'path traversal rejected' }, 403);
    const resolved = path.resolve(opts.staticRoot, '.' + decoded);
    const vendorRoot = path.resolve(opts.staticRoot, 'vendor');
    if (resolved !== vendorRoot && !resolved.startsWith(vendorRoot + path.sep)) {
      return sendJson(res, { error: 'path traversal rejected' }, 403);
    }
    if (!resolved.endsWith('.js')) return sendJson(res, { error: 'only .js vendored assets are served' }, 404);
    filePath = resolved; ctype = 'text/javascript; charset=utf-8'; withCsp = false;
  } else {
    return sendJson(res, { error: 'not found: only fixed static assets are served' }, 404);
  }
  let buf;
  try { buf = fs.readFileSync(filePath); } catch (e) {
    if (e && e.code === 'ENOENT') return sendJson(res, { error: 'static asset not found' }, 404);
    return sendJson(res, { error: 'static asset read error' }, 500);
  }
  res.statusCode = 200;
  res.setHeader('Content-Type', ctype);
  if (withCsp) res.setHeader('Content-Security-Policy', CSP_POLICY);
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('Content-Length', buf.length);
  res.end(method === 'HEAD' ? undefined : buf);
}

function handleProbe(opts, res, req, urlObj) {
  /* 查询参数白名单：仅允许单个 scenario ∈ 枚举 */
  const params = urlObj.searchParams;
  const scenarios = params.getAll('scenario');
  if (params.size !== 1 || scenarios.length !== 1 || !SCENARIOS.includes(scenarios[0])) {
    return sendJson(res, { error: 'scenario must be exactly one of: ' + SCENARIOS.join('|') }, 400);
  }
  /* sw8 单值校验：重复/畸形/超长一律 400 */
  const sw8Values = extractSw8Values(req.rawHeaders);
  if (sw8Values.length > 1) return sendJson(res, { error: 'duplicate sw8 header rejected' }, 400);
  const sw8 = sw8Values[0];
  const sw8Present = sw8 !== undefined;
  if (sw8Present && !isValidSw8(sw8)) return sendJson(res, { error: 'malformed sw8 header rejected' }, 400);
  /* 身份头只在服务端注入：缺失即拒绝转发，绝不硬编码 */
  if (!opts.jwt) return sendJson(res, { error: 'TRACE_PROBE_JWT not configured; probe forwarding disabled' }, 503);
  const sw8Forwarded = sw8Present && !opts.stripSw8;
  const target = new URL(opts.gatewayUrl);
  const headers = {
    host: target.host,
    accept: 'application/json',
    'user-agent': 'trace-lab-proxy/1.0 (local; browser tracing verification)',
    authorization: 'Bearer ' + opts.jwt,
  };
  if (sw8Forwarded) headers.sw8 = sw8;
  log(opts, `probe scenario=${scenarios[0]} sw8 recv=${sw8Present ? 1 : 0} fwd=${sw8Forwarded ? 1 : 0} strip=${opts.stripSw8 ? 1 : 0}`);
  /* 回执布尔位（非敏感）：浏览器是否携带 sw8 / 代理是否实际转发——含上游失败路径 */
  res.setHeader('X-Sw8-Received', sw8Present ? '1' : '0');
  res.setHeader('X-Sw8-Forwarded', sw8Forwarded ? '1' : '0');
  forwardToUpstream(opts, res, {
    url: opts.gatewayUrl + '/api/exam/_trace/probe?scenario=' + encodeURIComponent(scenarios[0]),
    method: 'GET',
    headers,
    onInfo: (ures) => {
      const rid = ures.headers['x-request-id'];
      if (rid) res.setHeader('X-Request-Id', String(rid));
    },
  });
}

function handleSegments(opts, res, req, body) {
  let parsed;
  try { parsed = JSON.parse(body.toString('utf8')); } catch { return sendJson(res, { error: 'segments payload is not valid JSON' }, 400); }
  const items = Array.isArray(parsed) ? parsed : [parsed];
  if (items.length === 0) return sendJson(res, { error: 'empty segments payload' }, 400);
  if (items.length > LIMITS.SEGMENT_MAX_ITEMS) return sendJson(res, { error: 'too many segments in one batch' }, 413);
  for (const seg of items) {
    if (!seg || typeof seg !== 'object' || Array.isArray(seg)) {
      return sendJson(res, { error: 'each segment must be an object' }, 400);
    }
    if (seg.service !== 'browser-local') {
      return sendJson(res, { error: "segment.service must be 'browser-local'" }, 422);
    }
    const spans = Array.isArray(seg.spans) ? seg.spans : [];
    for (const span of spans) {
      if (!span || typeof span !== 'object') return sendJson(res, { error: 'span must be an object' }, 400);
      if (!SPAN_OP_WHITELIST.has(span.operationName)) {
        return sendJson(res, { error: 'span.operationName not in whitelist: ' + SPAN_OP_WHITELIST.size + ' entries' }, 422);
      }
      if (span.tags !== undefined && span.tags !== null) {
        if (!Array.isArray(span.tags)) return sendJson(res, { error: 'span.tags must be an array' }, 400);
        for (const tag of span.tags) {
          if (!tag || typeof tag !== 'object' || typeof tag.key !== 'string') {
            return sendJson(res, { error: 'tag must be {key,value}' }, 400);
          }
          if (!SPAN_TAG_WHITELIST.has(tag.key)) return sendJson(res, { error: 'tag key not in whitelist (detailMode off ⇒ SDK sends none)' }, 422);
          if (tag.key === 'url' && !(typeof tag.value === 'string' && /^\/api\/exam\/_trace\/probe(?:\?scenario=(?:normal|error|timeout|async))?$/.test(tag.value))) {
            return sendJson(res, { error: 'tag url outside probe path rejected' }, 422);
          }
        }
      }
    }
  }
  const target = new URL(opts.oapUrl);
  log(opts, `segments items=${items.length} → ${target.host}`);
  forwardToUpstream(opts, res, {
    url: opts.oapUrl + SDK_PATHS.SEGMENTS,
    method: 'POST',
    headers: {
      host: target.host,
      'content-type': 'application/json',
      'content-length': Buffer.byteLength(body),
      'user-agent': 'trace-lab-proxy/1.0 (local; browser tracing verification)',
    },
    body,
  });
}

/* ---------------- 请求入口 ---------------- */
function isLocalWebHost(hostname, port, opts) {
  const actual = String(opts.actualPort);
  const portMatch = port === actual || (actual === '80' && (port === '' || port === null));
  return (hostname === '127.0.0.1' || hostname === 'localhost') && portMatch;
}
function checkHostAndOrigin(opts, req, urlObj) {
  const hostHdr = req.headers.host;
  if (typeof hostHdr !== 'string' || !hostHdr.length) return 'missing Host';
  let h;
  try { h = new URL('http://' + hostHdr); } catch { return 'malformed Host'; }
  if (!isLocalWebHost(h.hostname, h.port, opts)) return 'Host is not local loopback';
  const origin = req.headers.origin;
  if (origin !== undefined) {
    let o;
    try { o = new URL(String(origin)); } catch { return 'malformed Origin'; }
    if (!isLocalWebHost(o.hostname, o.port, opts) || o.protocol !== 'http:') return 'cross-origin request rejected';
  } else if (req.method !== 'GET' && req.method !== 'HEAD') {
    return 'missing Origin on non-GET request rejected';
  }
  return null;
}

export function createProxyServer(options) {
  const opts = options;
  const rateMap = new Map();
  const server = http.createServer((req, res) => {
    try { route(opts, rateMap, req, res); }
    catch (e) {
      log(opts, 'handler error: ' + e.message);
      if (!res.headersSent) sendJson(res, { error: 'internal proxy error' }, 500);
      else res.end();
    }
  });
  server.on('clientError', (_err, socket) => { if (socket.writable) socket.end('HTTP/1.1 400 Bad Request\r\n\r\n'); });
  return server;
}

function route(opts, rateMap, req, res) {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  let urlObj;
  try { urlObj = new URL(req.url, 'http://internal'); } catch {
    return sendJson(res, { error: 'malformed request URL' }, 400);
  }
  const pathname = urlObj.pathname;
  const method = req.method || 'GET';
  const ip = req.socket.remoteAddress || 'unknown';

  const hostOriginErr = checkHostAndOrigin(opts, req, urlObj);
  if (hostOriginErr) { log(opts, `${method} ${pathname} → 403 (${hostOriginErr})`); return sendJson(res, { error: hostOriginErr }, 403); }
  if (!rateCheck(rateMap, ip, 'all', opts.rateMaxRequests, Date.now())) { log(opts, `${method} ${pathname} → 429 (global rate)`); return sendJson(res, { error: 'rate limit exceeded' }, 429); }

  const isGetLike = method === 'GET' || method === 'HEAD';
  const staticDef = STATIC_FILES.some((f) => f.route === pathname) || pathname.startsWith('/vendor/');
  if (staticDef) {
    if (!isGetLike) return sendJson(res, { error: 'method not allowed for static assets' }, 405);
    return serveStatic(opts, res, pathname, method);
  }
  if (pathname === '/api/exam/_trace/probe') {
    if (method !== 'GET') return sendJson(res, { error: 'probe must be GET' }, 405);
    if (!rateCheck(rateMap, ip, 'probe', opts.rateMaxProbe, Date.now())) { log(opts, 'probe → 429 (probe rate)'); return sendJson(res, { error: 'probe rate limit exceeded' }, 429); }
    return handleProbe(opts, res, req, urlObj);
  }
  if (pathname === SDK_PATHS.SEGMENTS) {
    if (method !== 'POST') return sendJson(res, { error: 'segments upload must be POST' }, 405);
    const ct = String(req.headers['content-type'] || '');
    if (!ct.startsWith('application/json')) return sendJson(res, { error: 'segments must be application/json' }, 415);
    return readBody(req, res, (body) => handleSegments(opts, res, req, body));
  }
  if (SDK_REJECT_PATHS.has(pathname)) {
    log(opts, `${method} ${pathname} → 403 (SDK path not whitelisted; perf/error reporting is disabled)`);
    return sendJson(res, { error: 'path not allowed (only /v3/segments is accepted for browser reporting)' }, 403);
  }
  return sendJson(res, { error: 'not found: arbitrary forwarding is disabled' }, 404);
}

/* ---------------- 启动入口 ---------------- */
export function startProxy(options) {
  const opts = resolveOptions(options);
  const server = createProxyServer(opts);
  return new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(opts.port, opts.host, () => {
      opts.actualPort = server.address().port;
      resolve({ server, opts });
    });
  });
}

export function printStartupInfo(opts) {
  console.log('============================================================');
  console.log(' trace-lab 本地安全代理（仅监听 ' + opts.host + ':' + opts.actualPort + '）');
  console.log('   静态页   : http://' + opts.host + ':' + opts.actualPort + '/');
  console.log('   网关目标 : ' + opts.gatewayUrl);
  console.log('   OAP 目标 : ' + opts.oapUrl);
  console.log('   探针 JWT : ' + (opts.jwt ? '已配置（值不回显）' : '未配置——探针将返回 503'));
  console.log('   负对照   : ' + (opts.stripSw8 ? 'ON（剥离 sw8 后转发）' : 'OFF'));
  console.log('   路由白名单: 静态资源 / GET /api/exam/_trace/probe / POST /v3/segments');
  console.log('============================================================');
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isMain) {
  startProxy()
    .then(({ server, opts }) => {
      printStartupInfo(opts);
      const shutdown = () => server.close(() => process.exit(0));
      process.on('SIGINT', shutdown);
      process.on('SIGTERM', shutdown);
    })
    .catch((e) => { console.error('[trace-lab-proxy] 启动失败：' + e.message); process.exit(1); });
}
