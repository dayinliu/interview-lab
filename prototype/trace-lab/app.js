/* ============================================================
   prototype/trace-lab/app.js —— 验证页逻辑（设计 §3）
   纪律：
     1) 上报观察器（仅记录，不改写）必须先于 SDK 注册安装；
     2) ClientMonitor.register 必须在页面任何 fetch 之前调用；
     3) 页面绝不读取、保存或展示任何 JWT / Cookie / 授权头；
     4) 回执只渲染脱敏字段（状态 / 请求号 / 业务码 / sw8 有无）。
   ============================================================ */
'use strict';
(function () {
  var BUILD = 'm02-local-1';           // 固定构建号（serviceVersion）
  var PAGE_PATH = '/trace-lab';
  var PROBE_PATH = '/api/exam/_trace/probe';
  var SEGMENTS_PATH = '/v3/segments';
  var PERF_PREFIX = '/browser/perfData';
  var REPORT_INTERVAL_MS = 2000;        // traceTimeInterval（缩短上报周期）
  var WATCH_MS = 8000;                  // 上报观察窗口

  function $(id) { return document.getElementById(id); }
  function setText(id, v) { var el = $(id); if (el) el.textContent = v; }

  /* ---------- 1) 上报观察器：包一层 XHR prototype，先于 SDK 注册 ---------- */
  var uploadEvents = [];
  function pathOf(url) {
    try { return new URL(url, window.location.href).pathname; } catch (e) { return String(url); }
  }
  function installUploadObserver() {
    var proto = XMLHttpRequest.prototype;
    var origOpen = proto.open;
    var origSend = proto.send;
    proto.open = function (method, url) {
      this.__tlMeta = { method: String(method || '').toUpperCase(), url: String(url || '') };
      return origOpen.apply(this, arguments);
    };
    proto.send = function () {
      var meta = this.__tlMeta;
      var xhr = this;
      if (meta) {
        var p = pathOf(meta.url);
        var kind = p === SEGMENTS_PATH ? 'segments' : (p.indexOf(PERF_PREFIX) === 0 ? 'perf' : null);
        if (kind) {
          xhr.addEventListener('loadend', function () {
            var ev = { kind: kind, path: p, status: xhr.status, at: new Date() };
            uploadEvents.push(ev);
            renderUpload(ev);
          });
        }
      }
      return origSend.apply(this, arguments);
    };
  }

  /* ---------- 2) SDK 注册（任何 fetch 之前） ---------- */
  function registerSdk() {
    if (!window.ClientMonitor || typeof window.ClientMonitor.register !== 'function') {
      setText('sdk-status', 'SDK 状态：✗ vendor/skywalking-client-js-1.0.0.js 未加载（检查代理静态路由）');
      return false;
    }
    window.ClientMonitor.register({
      service: 'browser-local',
      serviceVersion: BUILD,
      pagePath: PAGE_PATH,
      collector: window.location.origin,
      useFmp: false,            // 1.0.0 已移除该开关；按设计要求显式传 false（兼容占位）
      enableSPA: false,
      jsErrors: false,
      apiErrors: false,
      resourceErrors: false,
      autoTracePerf: false,
      useWebVitals: false,
      detailMode: false,        // span 不携带自定义标签（隐私红线）
      traceSDKInternal: false,  // SDK 自身上报不生成 span、不注入 sw8（不递归）
      noTraceOrigins: [],
      traceTimeInterval: REPORT_INTERVAL_MS,
    });
    setText('cfg-build', BUILD);
    setText('cfg-origin', window.location.origin);
    setText('cfg-interval', String(REPORT_INTERVAL_MS));
    setText('sdk-status', 'SDK 状态：✓ 已注册（fetch 钩子就绪，探针请求将携带 sw8）');
    return true;
  }

  /* ---------- 3) 探针触发与脱敏回执 ---------- */
  var probing = false;
  var probeStartedAt = 0;
  function runProbe() {
    if (probing) return;
    var sel = $('scenario-sel');
    var scenario = sel ? sel.value : 'normal';
    probing = true;
    probeStartedAt = Date.now();
    var btn = $('probe-btn');
    if (btn) btn.disabled = true;
    ['rc-status', 'rc-code', 'rc-msg', 'rc-reqid', 'rc-env-traceid', 'rc-sw8-recv', 'rc-sw8-fwd'].forEach(function (id) { setText(id, '…'); });
    setText('up-status', '已发起请求；segment 上报窗口：每 ' + REPORT_INTERVAL_MS + ' ms 一轮，观察 ' + (WATCH_MS / 1000) + ' s…');

    /* 单次 fetch：SDK 钩子在发送前注入 sw8；页面不携带任何身份头 */
    fetch(PROBE_PATH + '?scenario=' + encodeURIComponent(scenario), {
      method: 'GET',
      credentials: 'omit',
      headers: { 'Accept': 'application/json' }
    }).then(function (res) {
      var recv = res.headers.get('X-Sw8-Received');
      var fwd = res.headers.get('X-Sw8-Forwarded');
      setText('rc-status', String(res.status));
      setText('rc-reqid', res.headers.get('X-Request-Id') || '（未返回）');
      setText('rc-sw8-recv', recv === '1' ? '是' : recv === '0' ? '否' : '（代理未标注）');
      setText('rc-sw8-fwd', fwd === '1' ? '是' : fwd === '0' ? '否（负对照生效）' : '（代理未标注）');
      return res.json().catch(function () { return null; }).then(function (body) {
        setText('rc-code', body && body.code !== undefined ? String(body.code) : '（无包络）');
        var msg = body && body.message ? String(body.message) : '—';
        setText('rc-msg', msg.length > 120 ? msg.slice(0, 120) + '…' : msg);
        setText('rc-env-traceid', body && body.traceId ? String(body.traceId) : '（无）');
      });
    }).catch(function (e) {
      setText('rc-status', '网络失败');
      setText('rc-code', '—'); setText('rc-msg', String(e && e.message ? e.message : e));
      setText('rc-reqid', '—'); setText('rc-env-traceid', '—');
      setText('rc-sw8-recv', '—'); setText('rc-sw8-fwd', '—');
    }).then(function () {
      probing = false;
      if (btn) btn.disabled = false;
      armUploadWatch();
    });
  }

  /* ---------- 4) 上报观察窗口 ---------- */
  var watchTimer = 0;
  function armUploadWatch() {
    if (watchTimer) window.clearInterval(watchTimer);
    var deadline = Date.now() + WATCH_MS;
    watchTimer = window.setInterval(function () {
      var seg = lastOf('segments', probeStartedAt);
      if (seg) {
        var ok = seg.status >= 200 && seg.status < 300;
        setText('up-status', ok
          ? '✓ 浏览器 segment 已上报（POST ' + seg.path + ' → HTTP ' + seg.status + '）。到 SkyWalking UI 用回执请求号所在时间窗查询 browser-local 服务即可看到同一 Trace。'
          : '✗ segment 上报失败（HTTP ' + seg.status + '）——检查代理日志与 OAP（127.0.0.1:12800 需按 docker-compose.proxy.yml 回环发布）。');
        window.clearInterval(watchTimer);
        watchTimer = 0;
      } else if (Date.now() > deadline) {
        setText('up-status', '观察窗口内未见 /v3/segments 上报——探针 segment 可能尚未产生（先完成一次回执成功的请求），或 SDK 未注册成功。');
        window.clearInterval(watchTimer);
        watchTimer = 0;
      }
    }, 500);
  }
  function lastOf(kind, sinceMs) {
    for (var i = uploadEvents.length - 1; i >= 0; i--) {
      var ev = uploadEvents[i];
      if (ev.kind === kind && (!sinceMs || (ev.at && ev.at.getTime() >= sinceMs))) return ev;
    }
    return null;
  }
  function renderUpload(ev) {
    var ul = $('upload-log');
    if (!ul) return;
    var li = document.createElement('li');
    var hh = function (n) { return (n < 10 ? '0' : '') + n; };
    li.textContent = hh(ev.at.getHours()) + ':' + hh(ev.at.getMinutes()) + ':' + hh(ev.at.getSeconds()) +
      '  ' + ev.kind + '  POST ' + ev.path + '  →  HTTP ' + ev.status +
      (ev.kind === 'perf' ? '（代理拒绝 · 预期，perf 已关闭）' : '');
    ul.appendChild(li);
    while (ul.childNodes.length > 12) { ul.removeChild(ul.firstChild); }
  }

  /* ---------- 启动顺序：观察器 → SDK → 事件绑定 ---------- */
  installUploadObserver();
  var ok = registerSdk();
  var btn = $('probe-btn');
  if (btn) {
    btn.addEventListener('click', runProbe);
    btn.disabled = !ok;
  }
})();
