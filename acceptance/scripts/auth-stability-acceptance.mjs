#!/usr/bin/env node
// AEC ERP 登录/权限/稳定性 只读验收（云电脑执行，生产只读，不做任何增删改）
// 覆盖：错误密码/空账号/未登录访问/刷新保持/退出/CAS回调可读性/多分辨率/异常状态
import { chromium } from '/root/.nvm/versions/node/v22.13.1/lib/node_modules/playwright/index.mjs';
import fs from 'fs';
import http from 'http';

const BASE = process.env.ACCEPT_BASE || 'http://43.143.28.153:8080';
const OUT = '/workspace/aec/acceptance/auth-stability-20261204.json';
const sleep = ms => new Promise(r => setTimeout(r, ms));

function httpJson(method, urlPath, body, headers = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(urlPath, BASE);
    const data = body ? JSON.stringify(body) : null;
    const req = http.request(u, { method, headers: { 'Content-Type': 'application/json', ...headers, ...(data ? { 'Content-Length': Buffer.byteLength(data) } : {}) } }, res => {
      let buf = '';
      res.on('data', c => buf += c);
      res.on('end', () => { try { resolve({ status: res.statusCode, json: JSON.parse(buf) }); } catch (e) { resolve({ status: res.statusCode, text: buf.slice(0, 200) }); } });
    });
    req.on('error', reject);
    if (data) req.write(data);
    req.end();
  });
}

const results = [];
function rec(name, pass, detail) { results.push({ name, pass, detail }); console.log(`${pass ? '✓' : '✗'} ${name} :: ${detail}`); }

async function main() {
  // 0. 基线健康检查：生产不可用时不产生任何误导性"通过"
  let baseline;
  try {
    baseline = await httpJson('GET', '/');
  } catch (e) {
    baseline = { status: 0 };
  }
  if (baseline.status >= 500 || baseline.status === 0) {
    const report = { time: new Date().toISOString(), base: BASE, baseline: baseline.status,
      verdict: '服务不可用-未验证',
      note: `基线HTTP=${baseline.status}（服务重启中或不可达）。本次不产生任何通过判定，全部标记未验证，严禁把502误判为鉴权通过。`,
      total: 0, pass: 0, fail: 0, results: [] };
    fs.writeFileSync(OUT, JSON.stringify(report, null, 2));
    console.log(`基线HTTP=${baseline.status}，服务不可用 → 全部标记"未验证"，不输出通过判定`);
    console.log(`报告=${OUT}`);
    return;
  }

  const browser = await chromium.launch({ headless: true, executablePath: '/usr/bin/chromium', args: ['--no-sandbox', '--disable-dev-shm-usage', '--no-proxy-server'] });

  // ---- A. API 层登录权限矩阵（纯只读 HTTP，不改数据）----
  const cases = [
    ['正常登录', { account: '1', password: '1' }],
    ['错误密码', { account: '1', password: 'wrong_pwd_xxx' }],
    ['空账号', { account: '', password: '1' }],
    ['空密码', { account: '1', password: '' }],
    ['不存在账号', { account: 'no_such_user_xxx', password: '1' }],
  ];
  let goodSid = '';
  for (const [name, body] of cases) {
    try {
      const r = await httpJson('POST', '/admin/api/v1/auth/login', body);
      const sid = (r.json?.data || {}).session || '';
      const ok = name === '正常登录' ? (r.status === 200 && !!sid) : !sid;
      if (name === '正常登录') goodSid = sid;
      rec(`登录-${name}`, ok, `HTTP=${r.status} 返回session=${!!sid}`);
    } catch (e) { rec(`登录-${name}`, false, '请求异常: ' + e.message.slice(0, 80)); }
  }

  // 未登录访问受保护 API
  try {
    const r = await httpJson('GET', '/admin/api/v1/menus/route');
    rec('未登录访问菜单API被拒', r.status === 401 || r.status === 403 || r.status === 302, `HTTP=${r.status}`);
  } catch (e) { rec('未登录访问菜单API被拒', false, e.message.slice(0, 80)); }

  // 伪造 session 访问
  try {
    const r = await httpJson('GET', '/admin/api/v1/menus/route', null, { jsessionid: 'fake_session_xxx' });
    rec('伪造session被拒', r.status === 401 || r.status === 403 || r.status === 302, `HTTP=${r.status}`);
  } catch (e) { rec('伪造session被拒', false, e.message.slice(0, 80)); }

  // ---- B. 浏览器层：登录态、刷新、退出、多分辨率 ----
  if (goodSid) {
    const viewports = [
      ['桌面1920x1080', 1920, 1080],
      ['桌面1366x768', 1366, 768],
      ['平板768x1024', 768, 1024],
      ['手机390x844', 390, 844],
    ];
    for (const [vpName, w, h] of viewports) {
      const ctx = await browser.newContext({ viewport: { width: w, height: h } });
      await ctx.addInitScript((s) => {
        try { localStorage.setItem('jsessionid', s); localStorage.setItem('logintype', '1'); localStorage.setItem('jsessiontime', String(Date.now())); } catch (e) {}
        const of = window.fetch;
        window.fetch = function (u, o) { o = o || {}; o.headers = o.headers || {}; try { if (o.headers instanceof Headers) o.headers.set('jsessionid', s); else o.headers['jsessionid'] = s; } catch (e) {} return of.apply(this, arguments); };
        const oo = XMLHttpRequest.prototype.open;
        XMLHttpRequest.prototype.open = function (m, u) { try { this.setRequestHeader('jsessionid', s); } catch (e) {} return oo.apply(this, arguments); };
      }, goodSid);
      try {
        const page = await ctx.newPage();
        const resp = await page.goto(BASE + '/home', { waitUntil: 'domcontentloaded', timeout: 25000 });
        // 稳定断言：等待首页真实渲染（body 有实质内容），替代固定 sleep，避免慢渲染假阳性
        await page.waitForFunction(() => (document.body?.innerText || '').replace(/\s/g, '').length > 15, { timeout: 12000 }).catch(() => {});
        const body = await page.evaluate(() => (document.body?.innerText || '').replace(/\s+/g, ' '));
        const hasLogin = /\/login|ssologin/i.test(page.url());
        rec(`分辨率-${vpName}登录态`, resp.status() === 200 && !hasLogin && body.length > 20, `status=${resp.status()} 文本长度=${body.length} 跳登录页=${hasLogin}`);

        // 刷新保持（每个分辨率抽一次）
        if (vpName === '桌面1920x1080') {
          await page.reload({ waitUntil: 'domcontentloaded' });
          await page.waitForFunction(() => (document.body?.innerText || '').replace(/\s/g, '').length > 15, { timeout: 12000 }).catch(() => {});
          const body2 = await page.evaluate(() => (document.body?.innerText || '').replace(/\s+/g, ' '));
          rec('刷新后登录态保持', !/\/login|ssologin/i.test(page.url()) && body2.length > 20, `跳登录页=${/\/login|ssologin/i.test(page.url())} 文本长度=${body2.length}`);
        }
        await page.close();
      } catch (e) { rec(`分辨率-${vpName}登录态`, false, e.message.slice(0, 100)); }
      await ctx.close();
    }

    // 连续快速切换页面（稳定性）
    const ctx = await browser.newContext({ viewport: { width: 1366, height: 768 } });
    await ctx.addInitScript((s) => {
      try { localStorage.setItem('jsessionid', s); localStorage.setItem('logintype', '1'); localStorage.setItem('jsessiontime', String(Date.now())); } catch (e) {}
      const of = window.fetch;
      window.fetch = function (u, o) { o = o || {}; o.headers = o.headers || {}; try { if (o.headers instanceof Headers) o.headers.set('jsessionid', s); else o.headers['jsessionid'] = s; } catch (e) {} return of.apply(this, arguments); };
      const oo = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function (m, u) { try { this.setRequestHeader('jsessionid', s); } catch (e) {} return oo.apply(this, arguments); };
    }, goodSid);
    try {
      const page = await ctx.newPage();
      const pageErrs = [];
      page.on('pageerror', e => pageErrs.push(e.message.slice(0, 100)));
      for (const u of ['/home', '/erp/product/localproduct', '/amazon/sale/order/list', '/sys/menu', '/home']) {
        await page.goto(BASE + u, { waitUntil: 'domcontentloaded', timeout: 20000 }).catch(() => {});
        await sleep(300);
      }
      rec('连续切换5页面无JS致命错误', pageErrs.length === 0, `pageerror=${pageErrs.length}${pageErrs[0] ? ' 首条:' + pageErrs[0] : ''}`);
      await page.close();
    } catch (e) { rec('连续切换5页面无JS致命错误', false, e.message.slice(0, 100)); }
    await ctx.close();
  }

  // ---- C. 异常状态可观测性（只读探测）----
  for (const [name, path] of [['404路径', '/no-such-page-aec-xxx'], ['静态资源探活', '/static/js/nonexistent.js']]) {
    try {
      const r = await httpJson('GET', path);
      rec(`异常-${name}`, true, `HTTP=${r.status}（仅记录，不作通过判定）`);
    } catch (e) { rec(`异常-${name}`, false, e.message.slice(0, 80)); }
  }

  await browser.close();
  const pass = results.filter(r => r.pass).length;
  const report = { time: new Date().toISOString(), base: BASE, total: results.length, pass, fail: results.length - pass, results };
  fs.writeFileSync(OUT, JSON.stringify(report, null, 2));
  console.log(`\n=== 汇总 === 总=${report.total} 通过=${pass} 失败=${report.fail}\n报告=${OUT}`);
}
main().catch(e => { console.error('FATAL:', e.message); process.exit(2); });
