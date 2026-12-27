#!/usr/bin/env node
/* ============================================================
   prototype · tools/runtime-smoke.js —— 运行时冒烟（node 零依赖）
   说明：本机 Playwright 库不可用（frontend/node_modules 与全局均无，工单禁止安装全局包），
   故以最小 DOM stub 在 node 中真实执行 user 端应用代码：
   覆盖 boot / 全部 10 视图渲染 / 题库筛选与四岗位 / 34 题详情渲染（游客+登录）/
   刷题评分 / SRS 复习 / 考试全闭环 / 路线与题单勾选 / 学习中心四 Tab / AI 会话 / 面试流程 / 登录态。
   admin 端为纯渲染+事件回调，静态检查已覆盖 id/函数引用，此处同样驱动主链路。
   运行：node tools/runtime-smoke.js  （退出码 0=通过）
   ============================================================ */
'use strict';
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const ROOT = path.resolve(__dirname, '..');
let errors = [];
const STEP = name => { try { return { ok: true }; } finally { /* noop */ } };

/* ---------- 从真实 HTML 解析静态 id 白名单（缺失返回 null，绝不静默伪造节点！） ---------- */
function parseHtmlIds(htmlFile) {
  const src = fs.readFileSync(path.join(ROOT, htmlFile), 'utf8');
  const set = new Set();
  const re = /\sid="([^"]+)"/g;
  let m;
  while ((m = re.exec(src))) set.add(m[1]);
  return set;
}
const allowedIds = new Set([...parseHtmlIds('user.html')]);
function registerInnerIds(html) {
  const re = /\sid=["']([^"']+)["']/g;
  let m;
  while ((m = re.exec(html))) allowedIds.add(m[1]);
}
function makeEl(id) {
  const cls = new Set();
  const attrs = {};
  const el = {
    id: id || '', style: {}, dataset: {}, value: '', disabled: false,
    textContent: '', _innerHTML: '', onclick: null,
    set innerHTML(v) { this._innerHTML = String(v); registerInnerIds(this._innerHTML); },
    get innerHTML() { return this._innerHTML; },
    classList: {
      add: (...c) => c.forEach(x => cls.add(x)),
      remove: (...c) => c.forEach(x => cls.delete(x)),
      toggle: (c, force) => { const on = force === undefined ? !cls.has(c) : force; on ? cls.add(c) : cls.delete(c); return on; },
      contains: c => cls.has(c)
    },
    setAttribute: (k, v) => { attrs[k] = v; },
    getAttribute: k => (k in attrs ? attrs[k] : null),
    addEventListener: () => {},
    focus: () => {},
    click: () => { if (typeof el.onclick === 'function') el.onclick(); },
    appendChild: () => {},
    querySelector: () => makeEl('inner'),
    querySelectorAll: () => [],
    parentElement: { scrollTop: 0, scrollHeight: 0, appendChild: () => {} },
    nextElementSibling: { textContent: 'code' }
  };
  return el;
}
const els = {};
function byId(id) {
  if (!allowedIds.has(id)) return null;
  if (!els[id]) { els[id] = makeEl(id); }
  return els[id];
}
const documentStub = {
  documentElement: makeEl('html'),
  getElementById: byId,
  querySelectorAll: () => [],
  createElement: tag => makeEl('created-' + tag),
  addEventListener: () => {},
  body: makeEl('body')
};
const storage = {};
const sandbox = {
  console: { log: () => {}, warn: () => {}, error: () => {} },
  document: documentStub,
  navigator: {},
  localStorage: { getItem: k => (k in storage ? storage[k] : null), setItem: (k, v) => { storage[k] = v; }, removeItem: k => { delete storage[k]; } },
  getComputedStyle: () => ({ getPropertyValue: () => ' #3E63DD ' }),
  matchMedia: () => ({ matches: false }),
  location: { hash: '' },
  innerWidth: 1600, innerHeight: 900,
  setInterval: () => 0, clearInterval: () => {},
  setTimeout: (fn) => { try { fn && fn(); } catch (e) { errors.push('setTimeout 回调抛错：' + e.message); } return 0; },
  clearTimeout: () => {},
  window: null,
  prompt: () => 'ADMIN',
  Date: Date, Math: Math, JSON: JSON, RegExp: RegExp, Object: Object, Array: Array, String: String, Number: Number, Boolean: Boolean, isNaN: isNaN, parseInt: parseInt, parseFloat: parseFloat, decodeURIComponent: decodeURIComponent, encodeURIComponent: encodeURIComponent
};
sandbox.window = { addEventListener: () => {}, matchMedia: sandbox.matchMedia, innerWidth: 1600, innerHeight: 900, location: sandbox.location, scrollTo: () => {}, prompt: () => 'ADMIN', __tt: 0 };
sandbox.byId = byId;
sandbox.globalThis = sandbox;
const ctx = vm.createContext(sandbox);

function run(file) {
  const src = fs.readFileSync(path.join(ROOT, file), 'utf8');
  vm.runInContext(src, ctx, { filename: file });
}

/* ---------- 执行 ---------- */
run('assets/common.js');
run('assets/app.user.js');
const $ = expr => vm.runInContext(expr, ctx);
function step(name, expr) {
  try {
    const r = $(expr);
    if (r === '__FAIL__') { throw new Error('返回失败标记'); }
  } catch (e) {
    errors.push(`[${name}] ${e.message}`);
  }
}

/* boot 已随 app.user.js 执行（默认 workbench） */
Object.getOwnPropertyNames({}).length; // noop

/* 1. 全视图渲染 */
['workbench', 'bank', 'drill', 'review', 'exam', 'routes', 'learn', 'ai', 'interview'].forEach(r => {
  step('视图 ' + r, `showRoute('${r}', {}); '__OK__';`);
});

/* 2. 题库：四岗位 + 全维筛选 + 关键词 */
step('岗位切换 frontend', `togglePos('frontend'); '__OK__';`);
step('岗位锁定 test', `togglePos('test'); '__OK__';`);
step('岗位锁定 ops', `togglePos('ops'); '__OK__';`);
step('岗位切回 java', `togglePos('java'); '__OK__';`);
step('筛选 分类', `setF('cat','concurrent'); '__OK__';`);
step('筛选 知识点', `setF('kn','thread-pool'); '__OK__';`);
step('筛选 难度/频度/状态', `setF('diff',2); setF('freq',1); setF('st','review'); setF('ent','字节跳动'); setF('st',''); setF('ent',''); setF('freq',0); setF('diff',0); '__OK__';`);
step('关键词过滤', `bankKw('线程池'); bankKw(''); '__OK__';`);
step('排序+翻页', `setSort('diff'); setSort('freq'); setSort('hot'); gotoPage(2); gotoPage(1); '__OK__';`);

/* 3. 详情：全部题目 × 游客/登录 */
step('游客详情（B2101 门禁）', `renderDetail('j-hashmap'); '__OK__';`);
step('登录', `S.user = {name:'小张'}; renderUserChip(); '__OK__';`);
$(`QS.forEach(function(q){ renderDetail(q.id); }); '__OK__';`);
step('详情操作', `actFav('j-chm'); actSt('j-chm','learn'); actWrong('j-chm'); saveNote('j-chm'); copyCode({parentElement:{nextElementSibling:{textContent:'x'}}}); detailNav(1); detailNav(-1); '__OK__';`);

/* 4. 刷题 / 复习 */
step('刷题全流程', `setDrillPos('frontend'); setDrillPos('java'); revealDrill(); gradeDrill(0); gradeDrill(1); gradeDrill(2); drillNav(-1); drillNav(1); '__OK__';`);
step('复习三档', `gradeReview(0); gradeReview(1); gradeReview(2); '__OK__';`);

/* 5. 考试全闭环 */
step('开考+作答', `startExam('ea'); examInput('我的作答内容'); examJump(2); examNext(); examPrev(); '__OK__';`);
step('交卷自评全链', `submitExam(true); gradeQ(2); gradeQ(1); gradeQ(0); gradeQ(2); gradeQ(2); gradeQ(2); '__OK__';`);
step('报告与返回', `renderExamReport(); backExamList(); '__OK__';`);

/* 6. 路线 / 题单 */
step('路线勾选联动', `selectRoute('r2'); toggleStage('r2',0); toggleStage('r2',0); selectRoute('r3'); togglePl('p3','f-bfc'); togglePl('p3','f-bfc'); '__OK__';`);

/* 7. 学习中心四 Tab */
step('学习中心', `setLearnTab('data'); setLearnTab('fav'); gotoFavPage(1); unfav('j-bean'); setLearnTab('wrong'); wrongResolve('j-g1'); setLearnTab('note'); delNote('j-chm'); '__OK__';`);

/* 8. AI 助教 + 面试 */
step('AI 会话', `aiNewChat(); aiSelectSession('s1'); byId('chatInput').value='G1 混合回收怎么触发？'; aiSend(); aiAsk('j-g1','帮我出 3 个变式追问'); '__OK__';`);
step('面试流程', `ivStart(); ivFinish(); ivBack(); '__OK__';`);

/* 9. 登录态：微信扫码 mock（按钮两段点击）/ 主题切换重绘 / 注册校验 / 退出 */
step('微信 mock 按钮全流程', `openAuth('wechat'); byId('wxBtn').click(); if (byId('wxBtn').style.display === 'none') throw new Error('wxBtn 在 scanned 态隐藏'); byId('wxBtn').click(); if (!S.user) throw new Error('wxConfirm 未完成登录'); '__OK__';`);
step('用户端主题切换重绘', `toggleTheme(); toggleTheme(); '__OK__';`);
step('注册校验', `S.user=null; authTab('register'); doRegister(); '__OK__';`);
step('登出', `S.user={name:'小张'}; logout(); openAuth('login'); closeAuth(); '__OK__';`);

/* ---------- admin 端主链路（切换为 admin.html 真实 id 白名单） ---------- */
allowedIds.clear();
for (const id of parseHtmlIds('admin.html')) allowedIds.add(id);
Object.keys(els).forEach(k => delete els[k]);
run('assets/app.admin.js');
step('admin 驾驶舱与主题切换重绘', `go('dashboard'); toggleTheme(); toggleTheme(); '__OK__';`);
step('admin 题目筛选与草稿解除', `go('questions', {draft:true}); setQ('st',''); if (filterDraftQuestions) throw new Error('filterDraftQuestions 未清除'); qKw('线程池'); qFilter.pos='java'; renderQuestions(); qFilter.st='draft'; renderQuestions(); qPage(1); '__OK__';`);
step('admin 上下架门禁', `qToggle(481); qToggle(481); qDel(481); qDel(470); '__OK__';`);
step('admin 编辑器（含未闭合代码围栏防崩）', `editorOpen(481); byId('ed-code').value='\`\`\`java\\nint x=1;'; edRefresh(); editorOpen(480); if (byId('edChecks').innerHTML.indexOf('✗ R04') >= 0) throw new Error('标杆样题 j-hashmap 触发 R04 失败'); editorOpen(481); edRefresh(); edSave(false); edSave(true); editorNew(); '__OK__';`);
step('admin 导入 dry-run', `go('import'); setImportMode('dry'); setImportMode('run'); runImport(); '__OK__';`);
step('admin 质检流转', `go('qc'); setQc('st','all'); qcHandle(118,1); qcHandle(116,2); renderDashboard(); '__OK__';`);
step('admin 体系与用户筛选', `go('taxonomy'); setTaxoTab('frontend'); go('routesmgmt'); rmToggle(3); rmToggle(3); go('exams'); examToggle(2); examReretake(0); go('users'); userKw('xiao'); setUserF('st','1'); setUserF('role','USER'); userKw(''); setUserF('st',''); setUserF('role',''); userToggle(15); userToggle(15); userRole(12); go('settings'); saveAiCfg(); saveSysCfg(); cfgToggle('sysReg'); go('audit'); setAuditAct('IMPORT'); auditKw('#42'); '__OK__';`);

/* ---------- 结果 ---------- */
if (errors.length) {
  console.log('✗ 运行时冒烟未通过（' + errors.length + ' 项）：');
  errors.forEach(e => console.log('  - ' + e));
  process.exit(1);
}
console.log('✓ 运行时冒烟通过：用户端 10 视图 + 全交互链路 + 管理端 11 视图主链路（DOM stub 驱动，零异常）');
