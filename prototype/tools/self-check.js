#!/usr/bin/env node
/* ============================================================
   prototype · tools/self-check.js —— 原型静态自验（node 零依赖）
   覆盖（对齐工单自验要求）：
     1) JS 语法：全部外链 assets/*.js + 页面内联 <script>（vm.Script 编译级校验）
     2) HTML 结构完整：DOCTYPE / 闭合 / 关键标签配平 / 重复 id / getElementById 目标存在
        / 事件属性(onclick|oninput|onchange|onkeydown)引用的函数已定义
     3) CSS 硬编码色值：页面 <style> 与 style="" 属性禁止 hex（assets/tokens.css 为 Token 源，豁免）
     4) 泄露扫描：http(s)://、www.、AKIA/SK 长密钥形态、PEM 私钥、真实公网 IP、外部站点词
   运行：node tools/self-check.js   （工作目录任意；退出码 0=通过）
   ============================================================ */
'use strict';
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const ROOT = path.resolve(__dirname, '..');
const files = {
  html: ['index.html', 'user.html', 'admin.html'].map(f => path.join(ROOT, f)),
  js: ['assets/common.js', 'assets/app.user.js', 'assets/app.admin.js'].map(f => path.join(ROOT, f)),
  css: [path.join(ROOT, 'assets', 'tokens.css')]
};
let failures = [];
const ok = (cond, msg) => { if (!cond) failures.push(msg); };

/* ---------- 1) JS 语法 ---------- */
function checkJsSyntax(name, code) {
  try { new vm.Script(code, { filename: name }); return true; }
  catch (e) { failures.push(`JS 语法错误 [${name}] ${e.message}`); return false; }
}
const externalJs = {};
files.js.forEach(f => {
  const name = path.relative(ROOT, f);
  const src = fs.readFileSync(f, 'utf8');
  externalJs[name] = src;
  checkJsSyntax(name, src);
});
files.js.concat(files.tools || []).forEach(() => {});
/* tools 自身语法 */
[path.join(__dirname, 'self-check.js')].forEach(f => checkJsSyntax('tools/self-check.js', fs.readFileSync(f, 'utf8')));

/* ---------- 2/3) HTML 检查 ---------- */
const definedFns = {}; // file -> Set(fnName)
Object.keys(externalJs).forEach(k => {
  const set = new Set();
  const re = /function\s+([A-Za-z_$][\w$]*)\s*\(/g;
  let m;
  while ((m = re.exec(externalJs[k]))) set.add(m[1]);
  const re2 = /(?:var|let|const)\s+([A-Za-z_$][\w$]*)\s*=\s*(?:function|\()/g;
  while ((m = re2.exec(externalJs[k]))) set.add(m[1]);
  definedFns[k] = set;
});
const globalFnNames = new Set(Object.values(definedFns).reduce((a, s) => { s.forEach(n => a.push(n)); return a; }, []));
const builtinOk = new Set(['toggleTheme', 'toast', 'tipShow', 'tipHide']); // common.js 提供
const eventFnRe = /on(?:click|input|change|keydown|submit)\s*=\s*"([^"]+)"/g;

files.html.forEach(f => {
  const rel = path.relative(ROOT, f);
  const src = fs.readFileSync(f, 'utf8');
  ok(/^﻿?<!DOCTYPE html>/i.test(src), `${rel} 缺少 <!DOCTYPE html>`);
  ok(/<\/html>\s*$/i.test(src), `${rel} 缺少 </html> 收尾`);
  ok(/<html[^>]*lang="zh-CN"/i.test(src), `${rel} 缺少 lang="zh-CN"`);
  ok(/<meta[^>]*name="viewport"/i.test(src), `${rel} 缺少 viewport meta`);

  /* 关键标签配平（粗粒度配平检查） */
  ['div', 'section', 'table', 'aside', 'main', 'button', 'select'].forEach(tag => {
    const open = (src.match(new RegExp('<' + tag + '(\\s|>)', 'g')) || []).length;
    const close = (src.match(new RegExp('</' + tag + '>', 'g')) || []).length;
    ok(open === close, `${rel} <${tag}> 标签不配平：开 ${open} / 闭 ${close}`);
  });

  /* 内联 <script>（无 src）语法检查；收集页面级 function 定义 */
  const scriptRe = /<script(?![^>]*\bsrc=)[^>]*>([\s\S]*?)<\/script>/gi;
  let sm;
  let inlineIdx = 0;
  while ((sm = scriptRe.exec(src))) {
    inlineIdx++;
    const code = sm[1];
    if (code.trim()) checkJsSyntax(`${rel}#inline-script-${inlineIdx}`, code);
    const set = new Set();
    const re = /function\s+([A-Za-z_$][\w$]*)\s*\(/g;
    let m;
    while ((m = re.exec(code))) set.add(m[1]);
    if (!definedFns[rel]) definedFns[rel] = new Set();
    set.forEach(n => definedFns[rel].add(n));
  }

  /* 重复 id */
  const ids = {};
  const idRe = /\sid="([^"]+)"/g;
  let im;
  while ((im = idRe.exec(src))) ids[im[1]] = (ids[im[1]] || 0) + 1;
  Object.keys(ids).forEach(id => { if (ids[id] > 1) failures.push(`${rel} 重复 id："${id}"（${ids[id]} 次）`); });

  /* getElementById 目标必须存在（同步扫描页面 HTML + 对应外链 app.*.js；动态模板生成的 id 纳入白名单） */
  const jsPaired = rel === 'user.html' ? 'assets/app.user.js' : rel === 'admin.html' ? 'assets/app.admin.js' : null;
  const dynIds = {};
  if (jsPaired) {
    const jsSrc = fs.readFileSync(path.join(ROOT, jsPaired), 'utf8');
    let dm;
    const dynIdRe = /id=(?:\\?["'])([A-Za-z_][\w-]*)(?:\\?["'])/g;
    while ((dm = dynIdRe.exec(jsSrc))) dynIds[dm[1]] = true;
    const geReJs = /getElementById\((['"])([^'"]+)\1\)/g;
    let gj;
    while ((gj = geReJs.exec(jsSrc))) {
      const id = gj[2];
      if (!ids[id] && !dynIds[id]) {
        failures.push(`${jsPaired} getElementById 引用了 ${rel} 中不存在的 id："${id}"`);
      }
    }
  }
  const geRe = /getElementById\((['"])([^'"]+)\1\)/g;
  let gm;
  while ((gm = geRe.exec(src))) {
    const id = gm[2];
    if (!ids[id] && !dynIds[id]) {
      failures.push(`${rel} getElementById 引用了不存在的静态 id："${id}"`);
    }
  }

  /* 事件属性引用的函数必须已定义（页面内联 + 外链 JS + common.js） */
  let em;
  eventFnRe.lastIndex = 0;
  while ((em = eventFnRe.exec(src))) {
    const expr = em[1];
    const fnRe = /([A-Za-z_$][\w$]*)\s*\(/g;
    let fm;
    while ((fm = fnRe.exec(expr))) {
      const fn = fm[1];
      const jsKeywords = new Set(['if', 'for', 'while', 'switch', 'catch', 'function', 'return', 'setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'parseInt', 'parseFloat', 'encodeURIComponent', 'decodeURIComponent', 'String', 'Number', 'Boolean', 'Array', 'Object', 'Math', 'Date', 'JSON', 'RegExp', 'alert', 'prompt', 'event', 'stopPropagation', 'preventDefault', 'classList', 'getElementById', 'querySelector', 'querySelectorAll', 'focus', 'toggle', 'add', 'remove', 'indexOf', 'push']);
      if (jsKeywords.has(fn)) continue;
      const defined = [...Object.values(definedFns)].some(s => s.has(fn)) || globalFnNames.has(fn) || builtinOk.has(fn);
      if (!defined) failures.push(`${rel} 事件处理器引用了未定义函数："${fn}()"（来自 ${expr.slice(0, 60)}…）`);
    }
  }

  /* 3) 硬编码色值：页面 <style> 与 style 属性内禁止 hex（tokens.css 豁免） */
  const styleBlocks = [...src.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/gi)].map(m => m[1]);
  const styleAttrs = [...src.matchAll(/style="([^"]*)"/g)].map(m => m[1]);
  const hexRe = /#[0-9a-fA-F]{3,8}\b/;
  styleBlocks.forEach((s, i) => {
    if (hexRe.test(s)) failures.push(`${rel} <style>#${i + 1} 含硬编码 hex 色值（必须 var(--lab-*)）`);
  });
  styleAttrs.forEach(s => {
    const hit = hexRe.exec(s);
    if (hit) failures.push(`${rel} style 属性含硬编码色值：${hit[0]}（来自 "${s.slice(0, 60)}"）`);
  });
  /* rgba/rgb() 直接调用同样禁止（Token 之外的颜色） */
  styleBlocks.forEach((s, i) => {
    const m = s.match(/rgba?\(\s*\d/);
    if (m) failures.push(`${rel} <style>#${i + 1} 含硬编码 rgba/rgb() 色值`);
  });
});

/* tokens.css 本体只允许在变量定义区出现 hex（变量源），检查无 rgba() 于非变量行 */
const tokensSrc = fs.readFileSync(files.css[0], 'utf8');
const tokensBody = tokensSrc.replace(/\/\*[\s\S]*?\*\//g, '');
{
  const bad = [];
  tokensBody.split('\n').forEach((line, i) => {
    if (/rgba?\(\s*\d/.test(line) && !/--lab-/.test(line)) bad.push(`assets/tokens.css:${i + 1} 非 Token 行含 rgba()：${line.trim().slice(0, 60)}`);
  });
  bad.forEach(b => failures.push(b));
}

/* ---------- 4) 泄露扫描（html + js + css） ---------- */
/* 站点词表沿用 07 §5 R01 口径；StackOverflowError 等 JVM 异常名按 R01 白名单豁免 */
const LEAK_SITE_RE = /(掘金|CSDN|博客园|简书|segmentfault|infoq|Stack\s?Overflow(?!Error)|面试鸭|牛客|知乎)/i;
const LEAK_KEY_RE = /(AKIA[0-9A-Z]{16}|sk-[A-Za-z0-9]{20,}|-----BEGIN[^-]*PRIVATE KEY|Bearer\s+[A-Za-z0-9._-]{25,})/;
const LEAK_URL_RE = /(https?:\/\/|www\.[a-z])/i;
const PUB_IP_RE = /\b(?!(?:10\.|127\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.|0\.0\.0\.0))(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\b/;
const allFiles = [...files.html, ...files.js, ...files.css];
allFiles.forEach(f => {
  const rel = path.relative(ROOT, f);
  const src = fs.readFileSync(f, 'utf8');
  const stripped = src.replace(/\/\*[\s\S]*?\*\//g, '/*C*/');
  if (LEAK_URL_RE.test(stripped)) failures.push(`${rel} 疑似外部 URL（http(s)/www.）—— 原型必须零外链`);
  if (LEAK_SITE_RE.test(stripped)) failures.push(`${rel} 命中外部站点词表`);
  if (LEAK_KEY_RE.test(stripped)) failures.push(`${rel} 命中密钥形态`);
  const ip = PUB_IP_RE.exec(stripped);
  if (ip) {
    const oct = [ip[1], ip[2], ip[3], ip[4]].map(Number);
    const isPrivate = oct[0] === 10 || (oct[0] === 172 && oct[1] >= 16 && oct[1] <= 31) || (oct[0] === 192 && oct[1] === 168) || oct[0] === 127 || (oct[0] === 0 && oct[1] === 0);
    const looksLikeIpLit = oct.every(n => n <= 255);
    if (!isPrivate && looksLikeIpLit) failures.push(`${rel} 疑似公网 IP 字面量：${ip[0]}`);
  }
});

/* ---------- 汇总 ---------- */
const rel = p => path.relative(ROOT, p);
console.log('== prototype 自验（node ' + process.version + '）==');
console.log(`JS 语法：${files.js.length + 1} 个文件编译校验完成`);
console.log(`HTML：${files.html.length} 个（结构 / 配平 / id / 事件引用）`);
console.log(`CSS：Token 豁免制硬编码扫描完成`);
console.log(`泄露：URL / 站点词 / 密钥形态 / 公网 IP 扫描完成`);
if (failures.length) {
  console.log(`\n✗ 未通过（${failures.length} 项）：`);
  failures.forEach(f => console.log('  - ' + f));
  process.exit(1);
} else {
  console.log('\n✓ 全部通过');
  process.exit(0);
}
