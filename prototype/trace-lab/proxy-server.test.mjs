/* ============================================================
   prototype/trace-lab/proxy-server.test.mjs —— 本地安全代理自动化测试
   运行：node --test proxy-server.test.mjs   （Node 20 内置 test runner，零依赖）
   策略：内置 mock Gateway 与 mock OAP（同进程回环临时端口），
        覆盖：合法探针转发（sw8 透传 / 浏览器身份头剥除 / 服务端注入 JWT）、
        TRACE_STRIP_SW8 负对照、畸形与重复 sw8 拒止、非法 scenario 拒止、
        缺失 JWT 拒止、跨域 / GraphQL / 任意路径拒止、/v3/segments 合法放行
        与非法 service / 超大包体拒止、频率限制。
   说明：测试内 JWT 为显式假值（LOCAL-TEST-ONLY…），绝不对应任何真实凭据。
   ============================================================ */
'use strict';

import { test, before, after, describe } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createProxyServer, resolveOptions, isValidSw8, extractSw8Values, LIMITS } from './proxy-server.mjs';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const TRACE_ROOT = path.dirname(fileURLToPath(import.meta.url));
const JWT = 'LOCAL-TEST-ONLY.not-a-real-token.value';
const b64 = (s) => Buffer.from(s, 'utf8').toString('base64');
const VALID_SW8 = ['1', b64('6ba7b810-9dad-11d1-80b4-00c04fd430c8'), b64('seg-0123abcd'), '0',
  b64('browser-local'), b64('instance-1'), b64('/trace-lab'), b64('127.0.0.1:18088')].join('-');

/* ---------- 测试基建：mock Gateway / mock OAP / 请求助手 ---------- */
const gwState = { last: null, status: 200, rid: 'req-test-0001' };
const oapState = { last: null };
const servers = [];

function startMock(kind) {
  return new Promise((resolve) => {
    const s = http.createServer((rq, rs) => {
      const chunks = [];
      rq.on('data', (c) => chunks.push(c));
      rq.on('end', () => {
        const rec = { method: rq.method, url: rq.url, headers: rq.headers, body: Buffer.concat(chunks).toString('utf8') };
        (kind === 'gw' ? gwState : oapState).last = rec;
        const mockHeaders = { 'content-type': 'application/json' };
        if (kind === 'gw') { mockHeaders['x-request-id'] = gwState.rid; }
        rs.writeHead(kind === 'gw' ? gwState.status : 200, mockHeaders);
        rs.end(kind === 'gw'
          ? JSON.stringify({ code: 0, message: 'ok', data: { scenario: 'normal' }, traceId: gwState.rid })
          : '{}');
      });
    });
    servers.push(s);
    s.listen(0, '127.0.0.1', () => resolve({ server: s, url: 'http://127.0.0.1:' + s.address().port }));
  });
}

function request(port, method, reqPath, headers = {}, body = null) {
  return new Promise((resolve, reject) => {
    const rq = http.request({ host: '127.0.0.1', port, method, path: reqPath, headers }, (rs) => {
      const chunks = [];
      rs.on('data', (c) => chunks.push(c));
      rs.on('end', () => resolve({
        status: rs.statusCode, headers: rs.headers, raw: rs.rawHeaders,
        body: Buffer.concat(chunks).toString('utf8'),
      }));
    });
    rq.on('error', reject);
    if (body) rq.write(body);
    rq.end();
  });
}

const proxies = [];
async function startProxyWith(opts) {
  const { server, opts: resolved } = await new Promise((resolve, reject) => {
    const o = resolveOptions(opts);
    const s = createProxyServer(o);
    s.listen(0, '127.0.0.1', () => { o.actualPort = s.address().port; resolve({ server: s, opts: o }); });
  });
  proxies.push(server);
  return { server, port: resolved.actualPort, opts: resolved };
}

let GW, OAP, MAIN; // 主代理（正常模式）

before(async () => {
  GW = await startMock('gw');
  OAP = await startMock('oap');
  MAIN = await startProxyWith({
    env: { TRACE_GATEWAY_URL: GW.url, TRACE_OAP_URL: OAP.url, TRACE_PROBE_JWT: JWT, TRACE_PROXY_PORT: '0' },
  });
});

after(async () => {
  await Promise.all([...proxies, ...servers].map((s) => new Promise((r) => s.close(r))));
});

/* ---------- 单元：sw8 校验 ---------- */
describe('sw8 校验器', () => {
  test('合法 sw8 通过', () => {
    assert.equal(isValidSw8(VALID_SW8), true);
  });
  test('畸形 / 超长 / 错误版本 / 段数不符 拒绝', () => {
    assert.equal(isValidSw8('abc'), false);
    assert.equal(isValidSw8('not-a-valid-sw8-header!!'), false);
    assert.equal(isValidSw8('2-' + VALID_SW8.slice(2)), false);
    assert.equal(isValidSw8(VALID_SW8 + '-extra'), false);
    assert.equal(isValidSw8('1-@ bad charset-'.padEnd(20, 'x') + '-0-a-b-c-d'), false);
    assert.equal(isValidSw8('1'.repeat(LIMITS.SW8_MAX_LENGTH + 1)), false);
    assert.equal(isValidSw8(''), false);
  });
  test('rawHeaders 重复提取', () => {
    assert.deepEqual(extractSw8Values(['sw8', 'a', 'Sw8', 'b']), ['a', 'b']);
    assert.deepEqual(extractSw8Values(['host', 'x']), []);
  });
});

/* ---------- 静态资源 ---------- */
describe('静态资源白名单与穿越防护', () => {
  test('GET / 提供 index.html（含 CSP 与 no-store）', async () => {
    const r = await request(MAIN.port, 'GET', '/');
    assert.equal(r.status, 200);
    assert.match(r.headers['content-type'], /text\/html/);
    assert.match(r.headers['content-security-policy'], /default-src 'self'/);
    assert.equal(r.headers['cache-control'], 'no-store');
    assert.match(r.body, /链路追踪验证页/);
  });
  test('GET /app.js、/style.css、/vendor 主脚本 200', async () => {
    for (const p of ['/app.js', '/style.css', '/vendor/skywalking-client-js-1.0.0.js']) {
      const r = await request(MAIN.port, 'GET', p);
      assert.equal(r.status, 200, p);
      assert.match(r.headers['content-type'], /(javascript|css|html)/, p);
    }
  });
  test('vendor 路径穿越（明文与编码形式）与任意路径拒止', async () => {
    for (const p of ['/vendor/../proxy-server.mjs', '/vendor/%2e%2e%2fproxy-server.mjs',
      '/vendor/../../backend/pom.xml', '/nope', '/api/user/login', '/actuator/health']) {
      const r = await request(MAIN.port, 'GET', p);
      assert.ok(r.status === 403 || r.status === 404, `${p} → ${r.status}（应为 403/404）`);
    }
  });
  test('静态资源不接受 POST / HEAD 提供主体', async () => {
    const post = await request(MAIN.port, 'POST', '/index.html', { origin: 'http://127.0.0.1:' + MAIN.port });
    assert.equal(post.status, 405);
    const head = await request(MAIN.port, 'HEAD', '/');
    assert.equal(head.status, 200);
    assert.equal(head.body, '');
  });
});

/* ---------- 探针转发 ---------- */
describe('探针转发：白名单、身份头、sw8', () => {
  test('合法探针：sw8 透传 + 浏览器伪造身份头剥除 + 服务端 JWT 注入', async () => {
    gwState.last = null;
    const r = await request(MAIN.port, 'GET', '/api/exam/_trace/probe?scenario=normal', {
      sw8: VALID_SW8,
      authorization: 'Bearer forged-by-browser',
      cookie: 'session=forged',
      'x-forwarded-for': '1.2.3.4',
      'x-forwarded-proto': 'https',
    });
    assert.equal(r.status, 200);
    assert.equal(gwState.last.headers.authorization, 'Bearer ' + JWT);
    assert.equal(gwState.last.headers.sw8, VALID_SW8, 'sw8 必须原样透传');
    assert.equal(gwState.last.headers.cookie, undefined);
    assert.equal(gwState.last.headers['x-forwarded-for'], undefined);
    assert.equal(gwState.last.headers['x-forwarded-proto'], undefined);
    assert.ok(!JSON.stringify(gwState.last.headers).includes('forged-by-browser'));
    assert.equal(gwState.last.url, '/api/exam/_trace/probe?scenario=normal');
    assert.equal(r.headers['x-sw8-received'], '1');
    assert.equal(r.headers['x-sw8-forwarded'], '1');
    assert.equal(r.headers['x-request-id'], gwState.rid);
    assert.match(r.body, /"code":0/);
  });
  test('无 sw8 探针：照常转发（received=0 / forwarded=0）', async () => {
    const r = await request(MAIN.port, 'GET', '/api/exam/_trace/probe?scenario=async');
    assert.equal(r.status, 200);
    assert.equal(gwState.last.headers.sw8, undefined);
    assert.equal(r.headers['x-sw8-received'], '0');
    assert.equal(r.headers['x-sw8-forwarded'], '0');
  });
  test('TRACE_STRIP_SW8=true 负对照：剥除后转发', async () => {
    const P = await startProxyWith({ env: { TRACE_GATEWAY_URL: GW.url, TRACE_OAP_URL: OAP.url, TRACE_PROBE_JWT: JWT }, stripSw8: true });
    try {
      const r = await request(P.port, 'GET', '/api/exam/_trace/probe?scenario=normal', { sw8: VALID_SW8 });
      assert.equal(r.status, 200);
      assert.equal(gwState.last.headers.sw8, undefined, '负对照下上游不得收到 sw8');
      assert.equal(r.headers['x-sw8-received'], '1');
      assert.equal(r.headers['x-sw8-forwarded'], '0');
    } finally { await new Promise((res) => P.server.close(res)); }
  });
  test('畸形 sw8 一律 400', async () => {
    const cases = ['abc', '2-' + VALID_SW8.slice(2), VALID_SW8 + '-extra', 'x'.repeat(LIMITS.SW8_MAX_LENGTH + 1)];
    for (const sw of cases) {
      const r = await request(MAIN.port, 'GET', '/api/exam/_trace/probe?scenario=normal', { sw8: sw });
      assert.equal(r.status, 400, 'sw8=' + sw.slice(0, 24) + '…');
    }
  });
  test('重复 sw8 头 400', async () => {
    const r = await request(MAIN.port, 'GET', '/api/exam/_trace/probe?scenario=normal', { sw8: [VALID_SW8, VALID_SW8] });
    assert.equal(r.status, 400);
  });
  test('非法 scenario / 多余参数 / 多值 400', async () => {
    for (const q of ['?scenario=boom', '?foo=1', '?scenario=normal&extra=1', '?scenario=normal&scenario=error', '?scenario=']) {
      const r = await request(MAIN.port, 'GET', '/api/exam/_trace/probe' + q);
      assert.equal(r.status, 400, q);
    }
  });
  test('缺失 TRACE_PROBE_JWT → 503 拒止转发', async () => {
    const P = await startProxyWith({ env: { TRACE_GATEWAY_URL: GW.url, TRACE_OAP_URL: OAP.url }, jwt: '' });
    try {
      gwState.last = null;
      const r = await request(P.port, 'GET', '/api/exam/_trace/probe?scenario=normal');
      assert.equal(r.status, 503);
      assert.equal(gwState.last, null, '不得触达网关');
    } finally { await new Promise((res) => P.server.close(res)); }
  });
  test('探针只接受 GET', async () => {
    const r = await request(MAIN.port, 'POST', '/api/exam/_trace/probe?scenario=normal',
      { origin: 'http://127.0.0.1:' + MAIN.port, 'content-type': 'application/json' }, '{}');
    assert.equal(r.status, 405);
  });
});

/* ---------- 浏览器上报 ---------- */
describe('POST /v3/segments 上报', () => {
  const seg = (over = {}) => JSON.stringify([Object.assign({
    service: 'browser-local',
    serviceInstance: 'm02-local-1',
    traceId: '6ba7b8109dad11d180b400c04fd430c8',
    traceSegmentId: 'seg-0123abcd',
    spans: [{ operationName: '/trace-lab', spanType: 'Exit', tags: [{ key: 'http.method', value: 'GET' }, { key: 'url', value: '/api/exam/_trace/probe?scenario=normal' }] }],
  }, over)]);
  test('合法上报放行：原样到达 OAP、不带浏览器身份头', async () => {
    oapState.last = null;
    const r = await request(MAIN.port, 'POST', '/v3/segments',
      { 'content-type': 'application/json', authorization: 'Bearer forged', origin: 'http://127.0.0.1:' + MAIN.port }, seg());
    assert.equal(r.status, 200);
    assert.equal(oapState.last.headers.authorization, undefined);
    assert.equal(oapState.last.headers['content-type'], 'application/json');
    assert.deepEqual(JSON.parse(oapState.last.body), JSON.parse(seg()));
    assert.equal(oapState.last.url, '/v3/segments');
  });
  test('对象（非数组）形式同样放行', async () => {
    const r = await request(MAIN.port, 'POST', '/v3/segments',
      { 'content-type': 'application/json', origin: 'http://127.0.0.1:' + MAIN.port },
      JSON.stringify({ service: 'browser-local', spans: [] }));
    assert.equal(r.status, 200);
  });
  test('非法 service / 操作名 / 敏感标签 拒止', async () => {
    const post = (body) => request(MAIN.port, 'POST', '/v3/segments',
      { 'content-type': 'application/json', origin: 'http://127.0.0.1:' + MAIN.port }, body);
    assert.equal((await post(seg({ service: 'other-svc' }))).status, 422);
    assert.equal((await post(seg({ spans: [{ operationName: '/api/user/login' }] }))).status, 422);
    assert.equal((await post(seg({ spans: [{ operationName: '/trace-lab', tags: [{ key: 'db.statement', value: 'SELECT 1' }] }] }))).status, 422);
    assert.equal((await post(seg({ spans: [{ operationName: '/trace-lab', tags: [{ key: 'url', value: '/api/user/login' }] }] }))).status, 422);
  });
  test('结构非法：非 JSON / 空数组 / 空段 400', async () => {
    const post = (body) => request(MAIN.port, 'POST', '/v3/segments',
      { 'content-type': 'application/json', origin: 'http://127.0.0.1:' + MAIN.port }, body);
    assert.equal((await post('not json')).status, 400);
    assert.equal((await post('[]')).status, 400);
    assert.equal((await post('[null]')).status, 400);
    assert.equal((await post('[1,2]')).status, 400);
  });
  test('超大包体 413 / 错误 Content-Type 415 / GET 405', async () => {
    const big = JSON.stringify([{ service: 'browser-local', spans: [], pad: 'x'.repeat(LIMITS.MAX_BODY_BYTES + 1) }]);
    const r1 = await request(MAIN.port, 'POST', '/v3/segments',
      { 'content-type': 'application/json', origin: 'http://127.0.0.1:' + MAIN.port }, big);
    assert.equal(r1.status, 413);
    const r2 = await request(MAIN.port, 'POST', '/v3/segments',
      { 'content-type': 'text/plain', origin: 'http://127.0.0.1:' + MAIN.port }, seg());
    assert.equal(r2.status, 415);
    const r3 = await request(MAIN.port, 'GET', '/v3/segments');
    assert.equal(r3.status, 405);
  });
});

/* ---------- 边界与安全 ---------- */
describe('边界：Host/Origin、SDK 其余路径、方法、频率', () => {
  test('跨域 Origin 与非本地 Host 拒止', async () => {
    for (const [hdr, val] of [['origin', 'http://evil.example'], ['origin', 'http://127.0.0.1:9999'],
      ['origin', 'null'], ['host', 'evil.com'], ['host', '0.0.0.0:' + MAIN.port]]) {
      const r = await request(MAIN.port, 'GET', '/api/exam/_trace/probe?scenario=normal', { [hdr]: val });
      assert.equal(r.status, 403, `${hdr}: ${val}`);
    }
  });
  test('SDK 其余上报路径按白名单拒绝（perf 已关闭）', async () => {
    for (const p of ['/browser/perfData', '/browser/perfData/resources', '/browser/errorLog', '/v3/segment', '/v3/management']) {
      const r = await request(MAIN.port, 'POST', p,
        { 'content-type': 'application/json', origin: 'http://127.0.0.1:' + MAIN.port }, '{}');
      assert.equal(r.status, 403, p);
    }
  });
  test('GraphQL / 任意 POST 转发拒止', async () => {
    for (const p of ['/graphql', '/v3/segments/../probe', '/gateway/debug']) {
      const r = await request(MAIN.port, 'POST', p,
        { 'content-type': 'application/json', origin: 'http://127.0.0.1:' + MAIN.port }, '{}');
      assert.ok(r.status === 403 || r.status === 404 || r.status === 405, `${p} → ${r.status}`);
    }
  });
  test('探针频率限制（独立低阈值实例）', async () => {
    const P = await startProxyWith({ env: { TRACE_GATEWAY_URL: GW.url, TRACE_OAP_URL: OAP.url, TRACE_PROBE_JWT: JWT }, rateMaxProbe: 2, rateMaxRequests: 10_000 });
    try {
      const codes = [];
      for (let i = 0; i < 4; i++) {
        codes.push((await request(P.port, 'GET', '/api/exam/_trace/probe?scenario=normal')).status);
      }
      assert.deepEqual(codes.slice(0, 2), [200, 200]);
      assert.equal(codes[2], 429);
    } finally { await new Promise((res) => P.server.close(res)); }
  });
  test('上游不可达 → 502', async () => {
    const P = await startProxyWith({ env: { TRACE_GATEWAY_URL: 'http://127.0.0.1:1', TRACE_OAP_URL: OAP.url, TRACE_PROBE_JWT: JWT } });
    try {
      const r = await request(P.port, 'GET', '/api/exam/_trace/probe?scenario=normal');
      assert.equal(r.status, 502);
    } finally { await new Promise((res) => P.server.close(res)); }
  });
  test('vendor 主脚本与 npm 锁定值一致（SHA256 完整性）', () => {
    const buf = fs.readFileSync(path.join(TRACE_ROOT, 'vendor', 'skywalking-client-js-1.0.0.js'));
    assert.equal(crypto.createHash('sha256').update(buf).digest('hex'),
      '70cdc481e1835bf96eec0e5ba5c76a11d19b7d3548d885e825b9eec9e3abe552');
  });
  test('上游响应超 1MB 立即返回 502 不挂起', async () => {
    const bigGw = http.createServer((_req, res) => {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(Buffer.alloc(1024 * 1024 + 4096, 0x61));
    });
    await new Promise((r) => bigGw.listen(0, '127.0.0.1', r));
    const P = await startProxyWith({
      env: { TRACE_GATEWAY_URL: 'http://127.0.0.1:' + bigGw.address().port, TRACE_OAP_URL: OAP.url, TRACE_PROBE_JWT: JWT },
    });
    try {
      const r = await request(P.port, 'GET', '/api/exam/_trace/probe?scenario=normal');
      assert.equal(r.status, 502);
      assert.match(r.body, /too large/);
    } finally {
      await new Promise((r) => P.server.close(r));
      await new Promise((r) => bigGw.close(r));
    }
  });
  test('缺失 vendor 脚本返回 404 且不回显文件名；无端口 localhost Origin 拒止 403；segments url 前缀绕过拒止 422', async () => {
    const missing = await request(MAIN.port, 'GET', '/vendor/does-not-exist.js');
    assert.equal(missing.status, 404);
    assert.doesNotMatch(missing.body, /does-not-exist/);

    const portlessOrigin = await request(MAIN.port, 'GET', '/api/exam/_trace/probe?scenario=normal', {
      origin: 'http://localhost',
    });
    assert.equal(portlessOrigin.status, 403);

    const badUrlSeg = await request(MAIN.port, 'POST', '/v3/segments', {
      'content-type': 'application/json',
      origin: 'http://127.0.0.1:' + MAIN.port,
    }, JSON.stringify([{
      service: 'browser-local',
      spans: [{ operationName: '/trace-lab', tags: [{ key: 'url', value: '/api/exam/_trace/probe_evil' }] }],
    }]));
    assert.equal(badUrlSeg.status, 422);
  });
});
