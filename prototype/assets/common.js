/* ============================================================
   prototype · common.js —— 三页共享：主题 / 提示 / 工具 / 图表
   图表实现遵循 docs/03 §6.3 dataviz 纪律：
   分类色按 slot 固定顺序、≤3 系列全对比、线端/点旁直接标注、
   网格线与文字用中性 token、双 Y 轴禁止。
   ============================================================ */
'use strict';

/* ---------- 主题（localStorage lab-theme → prefers-color-scheme） ---------- */
function toggleTheme() {
  var cur = document.documentElement.getAttribute('data-theme');
  var nxt = cur === 'dark' ? 'light' : 'dark';
  document.documentElement.setAttribute('data-theme', nxt);
  try { localStorage.setItem('lab-theme', nxt); } catch (e) { /* file:// 隐私模式忽略 */ }
  if (typeof window.onThemeChange === 'function') {
    try { window.onThemeChange(nxt); } catch (e) { /* ignore */ }
  }
}

/* ---------- 轻提示 / 图表十字提示 ---------- */
function toast(msg) {
  var t = document.getElementById('tip');
  if (!t) { return; }
  t.style.display = 'block';
  t.textContent = msg;
  clearTimeout(window.__tt);
  window.__tt = setTimeout(function () { t.style.display = 'none'; }, 1600);
}
function tipShow(html, x, y) {
  var tip = document.getElementById('tip');
  if (!tip) { return; }
  tip.innerHTML = html;
  tip.style.display = 'block';
  tip.style.left = Math.min(x + 14, window.innerWidth - tip.offsetWidth - 10) + 'px';
  tip.style.top = Math.min(y + 14, window.innerHeight - tip.offsetHeight - 10) + 'px';
}
function tipHide() {
  var tip = document.getElementById('tip');
  if (tip) { tip.style.display = 'none'; }
}

/* ---------- 工具 ---------- */
/** 读取当前主题下 token 计算值（图表描边/文字必须经 token，禁止硬编码色值） */
function cssv(name) {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
}
function esc(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}
/** 确定性伪随机（原型图表数据逐次渲染保持一致，避免每次切换视图数值跳变） */
function seeded(n) {
  var x = Math.sin(n * 12.9898) * 43758.5453;
  return x - Math.floor(x);
}
function pad2(n) { return (n < 10 ? '0' : '') + n; }

/* ---------- 图表一：多系列趋势折线（十字线 + 线端直接标注） ---------- */
/** series: [{name, data:[...]}]，≤3 条（03 §6.3 全对比上限） */
function renderTrendChart(boxId, series, opt) {
  var box = document.getElementById(boxId);
  if (!box) { return; }
  opt = opt || {};
  var days = series[0].data.length;
  var W = opt.w || 660, H = opt.h || 220;
  var pad = { l: 34, r: 92, t: 14, b: 26 };
  var max = opt.max || 20;
  var i, k, gy;
  function x(idx) { return pad.l + idx * (W - pad.l - pad.r) / (days - 1); }
  function y(v) { return H - pad.b - v * (H - pad.t - pad.b) / max; }
  var g = '';
  for (k = 0; k <= 4; k++) {
    gy = y(max / 4 * k);
    g += '<line x1="' + pad.l + '" y1="' + gy + '" x2="' + (W - pad.r) + '" y2="' + gy +
      '" stroke="' + cssv('--lab-chart-grid') + '" stroke-width="1"/>' +
      '<text x="' + (pad.l - 6) + '" y="' + (gy + 4) + '" text-anchor="end" style="font-size:11px;fill:' +
      cssv('--lab-text-3') + '">' + Math.round(max / 4 * k) + '</text>';
  }
  var paths = '', ends = '';
  series.forEach(function (s, si) {
    var c = cssv('--lab-chart-' + (si + 1));
    paths += '<path d="' + s.data.map(function (v, idx) { return (idx ? 'L' : 'M') + x(idx) + ',' + y(v); }).join('') +
      '" fill="none" stroke="' + c + '" stroke-width="2" stroke-linejoin="round"/>';
    ends += '<circle cx="' + x(days - 1) + '" cy="' + y(s.data[days - 1]) + '" r="4" fill="' + c + '"/>' +
      '<text x="' + (x(days - 1) + 8) + '" y="' + (y(s.data[days - 1]) + 4) +
      '" style="font-size:12px;font-weight:600;fill:' + cssv('--lab-text-1') + '">' + esc(s.name) + ' ' + s.data[days - 1] + '</text>';
  });
  box.innerHTML = '<svg width="100%" viewBox="0 0 ' + W + ' ' + H + '" style="display:block">' + g + paths + ends +
    '<line class="jc-cross" x1="0" y1="' + pad.t + '" x2="0" y2="' + (H - pad.b) +
    '" stroke="' + cssv('--lab-chart-axis') + '" stroke-dasharray="3 3" style="display:none"/></svg>';
  var svgEl = box.querySelector('svg'), cross = box.querySelector('.jc-cross');
  svgEl.addEventListener('mousemove', function (e) {
    var r = svgEl.getBoundingClientRect(), sx = W / r.width;
    var idx = Math.max(0, Math.min(days - 1, Math.round(((e.clientX - r.left) * sx - pad.l) / ((W - pad.l - pad.r) / (days - 1)))));
    cross.setAttribute('x1', x(idx)); cross.setAttribute('x2', x(idx)); cross.style.display = 'block';
    var rows = series.map(function (s, si) {
      return '<div class="tt-row"><span class="dot" style="background:' + cssv('--lab-chart-' + (si + 1)) +
        '"></span>' + esc(s.name) + '<span class="tt-val">' + s.data[idx] + '</span></div>';
    }).join('');
    tipShow('<div class="tt-title">' + esc(opt.tipTitle || '') + (opt.tipTitle ? ' · ' : '') + '第 ' + (idx + 1) + ' 日</div>' + rows, e.clientX, e.clientY);
  });
  svgEl.addEventListener('mouseleave', function () { cross.style.display = 'none'; tipHide(); });
}

/* ---------- 图表二：雷达（单系列 + 值直接标注） ---------- */
function renderRadar(id, data, size) {
  var el = document.getElementById(id);
  if (!el) { return; }
  size = size || 300;
  var cx = size / 2, cy = size / 2 + 6, R = size / 2 - 46, n = data.length, s = '', k;
  function pt(i, r) {
    var a = -Math.PI / 2 + i * 2 * Math.PI / n;
    return [cx + Math.cos(a) * r, cy + Math.sin(a) * r];
  }
  for (k = 1; k <= 4; k++) {
    s += '<polygon points="' + data.map(function (_, i) { return pt(i, R * k / 4).join(','); }).join(' ') +
      '" fill="none" stroke="' + cssv('--lab-chart-grid') + '"/>';
  }
  data.forEach(function (d, i) {
    s += '<line x1="' + cx + '" y1="' + cy + '" x2="' + pt(i, R)[0] + '" y2="' + pt(i, R)[1] +
      '" stroke="' + cssv('--lab-chart-grid') + '"/>';
    var lp = pt(i, R + 20);
    s += '<text x="' + lp[0] + '" y="' + lp[1] + '" text-anchor="middle" style="font-size:12px;fill:' +
      cssv('--lab-text-2') + '">' + esc(d[0]) + '</text>';
  });
  var c = cssv('--lab-chart-1');
  s += '<polygon points="' + data.map(function (d, i) { return pt(i, R * d[1] / 100).join(','); }).join(' ') +
    '" fill="' + c + '" fill-opacity=".18" stroke="' + c + '" stroke-width="2"/>';
  data.forEach(function (d, i) {
    var p = pt(i, R * d[1] / 100);
    s += '<circle cx="' + p[0] + '" cy="' + p[1] + '" r="4" fill="' + c + '" stroke="' + cssv('--lab-bg-card') + '" stroke-width="2"/>' +
      '<text x="' + p[0] + '" y="' + (p[1] - 8) + '" text-anchor="middle" style="font-size:11px;font-weight:600;fill:' +
      cssv('--lab-text-1') + '">' + d[1] + '</text>';
  });
  el.innerHTML = '<svg width="100%" viewBox="0 0 ' + size + ' ' + (size + 10) + '">' + s + '</svg>';
}

/* ---------- 图表三：日历热力图（顺序蓝阶 seq-1..5，单元格提示） ---------- */
function renderHeatmap(id, days, cols, label) {
  var el = document.getElementById(id);
  if (!el) { return; }
  el.style.gridTemplateColumns = 'repeat(' + cols + ',1fr)';
  var s = '', i, v, lvl, bg;
  for (i = days - 1; i >= 0; i--) {
    var r = seeded(i + 1);
    v = r < 0.18 ? 0 : Math.round(r * 18 + 1);
    lvl = v === 0 ? 0 : (v < 4 ? 1 : v < 8 ? 2 : v < 12 ? 3 : v < 16 ? 4 : 5);
    bg = lvl === 0 ? cssv('--lab-bg-subtle') : cssv('--lab-seq-' + lvl);
    s += '<div class="hm-cell" style="background:' + bg + '" data-v="' + v + '" data-d="' + i + '"></div>';
  }
  el.innerHTML = s;
  Array.prototype.forEach.call(el.querySelectorAll('.hm-cell'), function (c) {
    c.addEventListener('mousemove', function (e) {
      var d = +c.getAttribute('data-d');
      tipShow('<div class="tt-title">' + (label || '学习') + ' · ' + (d === 0 ? '今天' : d + ' 天前') +
        '</div><div class="tt-row">学习题次<span class="tt-val">' + c.getAttribute('data-v') + '</span></div>', e.clientX, e.clientY);
    });
    c.addEventListener('mouseleave', tipHide);
  });
}

/* ---------- 图表四：分数环（自评分报告） ---------- */
function renderScoreRing(id, score, colorToken) {
  var el = document.getElementById(id);
  if (!el) { return; }
  var C = 2 * Math.PI * 52;
  el.innerHTML = '<svg viewBox="0 0 120 120" style="width:120px;height:120px">' +
    '<circle cx="60" cy="60" r="52" fill="none" stroke="' + cssv('--lab-bg-subtle') + '" stroke-width="10"/>' +
    '<circle cx="60" cy="60" r="52" fill="none" stroke="' + cssv(colorToken || '--lab-success') + '" stroke-width="10" ' +
    'stroke-dasharray="' + C.toFixed(1) + '" stroke-dashoffset="' + (C * (1 - score / 100)).toFixed(1) +
    '" stroke-linecap="round" transform="rotate(-90 60 60)"/>' +
    '<text x="60" y="66" text-anchor="middle" style="font-size:26px;font-weight:700;fill:' +
    cssv('--lab-text-1') + '">' + score + '</text></svg>';
}
