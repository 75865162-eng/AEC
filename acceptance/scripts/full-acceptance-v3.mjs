#!/usr/bin/env node
// AEC ERP 全系统逐页验收 v3（云电脑执行，生产只读，不修改任何数据）
// v3 改进：1) 修复 playwright 模块路径为 v22.22.3  2) 保留全部 4xx/5xx（含400），不再一刀切当假阳性
//         3) 加长渲染等待并稳定轮询  4) 记录每页数据读取迹象(表格行/列表项/文本)  5) 重点标注商品分析页
import { chromium } from '/root/.nvm/versions/node/v22.22.3/lib/node_modules/playwright/index.mjs';
import fs from 'fs';
import path from 'path';
import http from 'http';

const BASE = process.env.ACCEPT_BASE || 'http://43.143.28.153:8080';
const OUT_DIR = '/workspace/aec/acceptance';
const SHOTS = path.join(OUT_DIR, 'shots-v3');
try { fs.mkdirSync(SHOTS, { recursive: true }); } catch (e) {}
const sleep = ms => new Promise(r => setTimeout(r, ms));
const FOCUS = process.env.FOCUS_URL || ''; // 单页聚焦模式

function httpJson(method, urlPath, body, headers = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(urlPath, BASE);
    const data = body ? JSON.stringify(body) : null;
    const req = http.request(u, { method, headers: { 'Content-Type': 'application/json', ...headers, ...(data ? { 'Content-Length': Buffer.byteLength(data) } : {}) } }, res => {
      let buf = ''; res.on('data', c => buf += c);
      res.on('end', () => { try { resolve({ status: res.statusCode, json: JSON.parse(buf) }); } catch (e) { resolve({ status: res.statusCode, text: buf.slice(0, 300) }); } });
    });
    req.on('error', reject); if (data) req.write(data); req.end();
  });
}

function collectRoutes(nodes, parent = '', out = []) {
  for (const n of nodes || []) {
    const p = n.path || '';
    const full = (parent && !p.startsWith('/')) ? (parent.replace(/\/$/, '') + '/' + p) : p;
    const title = (n.meta && n.meta.title) || n.title || '';
    if (p && n.component && n.hidden !== true && !full.includes(':')) out.push({ path: full, title });
    if (n.children) collectRoutes(n.children, full, out);
  }
  const seen = new Set();
  return out.filter(r => { if (seen.has(r.path)) return false; seen.add(r.path); return true; });
}

// 页面数据读取迹象：表格行、列表项、卡片、含中文/数字的实质文本
async function probeData(page) {
  return await page.evaluate(() => {
    const d = document;
    const rows = d.querySelectorAll('table tbody tr, .el-table__body-wrapper tbody tr, [role="row"]').length;
    const items = d.querySelectorAll('.el-card, .el-table, ul li, .list-item, .ant-card, .card').length;
    const text = (d.body?.innerText || '').replace(/\s+/g, ' ').trim();
    const cn = (text.match(/[\u4e00-\u9fa5]/g) || []).length;
    const digits = (text.match(/\d/g) || []).length;
    const skeleton = /loading|加载中|skeleton/i.test(text) && text.length < 40;
    return { rows, items, textLen: text.replace(/\s/g, '').length, cn, digits, skeleton, snippet: text.slice(0, 160) };
  });
}

async function main() {
  const login = await httpJson('POST', '/admin/api/v1/auth/login', { account: '1', password: '1' });
  const sid = (login.json?.data || {}).session || '';
  if (!sid) { console.error('登录失败', JSON.stringify(login).slice(0, 200)); process.exit(2); }
  const routeResp = await httpJson('GET', '/admin/api/v1/menus/route', null, { jsessionid: sid });
  let routes = collectRoutes(routeResp.json?.data);
  console.log(`登录成功，路由总数=${routes.length}`);

  const browser = await chromium.launch({ headless: true, executablePath: '/usr/bin/chromium', args: ['--no-sandbox', '--disable-dev-shm-usage', '--no-proxy-server'] });
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  await ctx.addInitScript((s) => {
    try { localStorage.setItem('jsessionid', s); localStorage.setItem('logintype', '1'); localStorage.setItem('jsessiontime', String(Date.now())); } catch (e) {}
    const of = window.fetch;
    window.fetch = function (u, o) { o = o || {}; o.headers = o.headers || {}; try { if (o.headers instanceof Headers) o.headers.set('jsessionid', s); else o.headers['jsessionid'] = s; } catch (e) {} return of.apply(this, arguments); };
    const oo = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (m, u) { try { this.setRequestHeader('jsessionid', s); } catch (e) {} return oo.apply(this, arguments); };
  }, sid);
  await ctx.addCookies([{ name: 'jsessionid', value: sid, url: BASE }]);

  // cancelToken 取消类确实属假阳性（axios 主动取消的 400），但保留记录；其余 4xx/5xx 全部如实记录
  const CANCEL = /cancel(led|Token)|请求已取消|ERR_CANCELED/i;
  const FATAL_JS = /ChunkLoadError|Cannot read propert|is not a function|TypeError|ReferenceError|undefined is not|Cannot access .* before initialization|Unexpected token/i;

  if (FOCUS) routes = routes.filter(r => r.path === FOCUS || r.path.includes(FOCUS));
  const results = [];
  let idx = 0;
  for (const route of routes) {
    idx++;
    const url = route.path;
    const page = await ctx.newPage();
    const consoleErrs = [], netFails = [], pageErrs = [];
    page.on('console', m => { if (m.type() === 'error') consoleErrs.push(m.text().slice(0, 300)); });
    page.on('pageerror', e => pageErrs.push((e.stack || e.message || '').slice(0, 400)));
    page.on('response', resp => {
      const st = resp.status();
      const u = resp.url();
      if (st >= 400 && /\/(api|admin|amazon|erp|finance|fin)\//i.test(u)) {
        netFails.push({ status: st, url: u.replace(BASE, '').split('?')[0] });
      }
    });
    let status = 0, finalUrl = '', data = { rows: 0, items: 0, textLen: 0, cn: 0, digits: 0, skeleton: false, snippet: '' }, fatal = false, navErr = '';
    try {
      const resp = await page.goto(BASE + url, { waitUntil: 'domcontentloaded', timeout: 30000 });
      status = resp ? resp.status() : 0;
      // 稳定渲染等待：轮询实质内容出现（表格行/中文文本），最多 10s，且不早于 2s
      await sleep(1500);
      for (let t = 0; t < 8; t++) {
        const probe = await probeData(page);
        if (probe.rows > 0 || probe.textLen > 60) break;
        await sleep(1000);
      }
      await sleep(800);
      finalUrl = page.url().replace(BASE, '');
      data = await probeData(page);
      fatal = FATAL_JS.test([...pageErrs, ...consoleErrs].join(' '));
    } catch (e) {
      navErr = (e.message || '').slice(0, 160);
      data.snippet = 'NAV_ERR: ' + navErr;
    }

    const realConsoleErrs = consoleErrs.filter(e => !CANCEL.test(e));
    const serverErrs = netFails.filter(f => f.status >= 500);
    const clientErrs = netFails.filter(f => f.status >= 400 && f.status < 500);
    const redirectedToLogin = /\/login|ssologin/i.test(finalUrl);
    // 判定：致命JS 或 5xx 或 跳登录 或 导航失败 或 空页面(textLen<15且无表格行) → FAIL
    const ok = !fatal && serverErrs.length === 0 && !redirectedToLogin && !navErr && status < 400 && (data.textLen >= 15 || data.rows > 0) && !data.skeleton;
    const rec = {
      no: idx, url, title: route.title, status, finalUrl, ok,
      data: { rows: data.rows, items: data.items, textLen: data.textLen, cn: data.cn, digits: data.digits, skeleton: data.skeleton, snippet: data.snippet },
      fatalJS: fatal, pageErrs: pageErrs.slice(0, 4), consoleErrs: realConsoleErrs.slice(0, 4),
      serverErrs: serverErrs.slice(0, 6), clientErrs: clientErrs.slice(0, 6),
      cancelFiltered: (consoleErrs.length - realConsoleErrs.length),
      navErr, focus: url === '/amazon/sale/listing',
      reasons: []
    };
    if (fatal) rec.reasons.push('致命JS错误');
    if (serverErrs.length) rec.reasons.push(`后端5xx(${serverErrs.length})`);
    if (redirectedToLogin) rec.reasons.push('跳转登录页');
    if (navErr) rec.reasons.push('导航失败');
    if (status >= 400) rec.reasons.push(`HTTP ${status}`);
    if (data.textLen < 15 && data.rows === 0) rec.reasons.push('页面无内容');
    if (data.skeleton) rec.reasons.push('仅骨架屏');
    if (!ok) {
      const shot = path.join(SHOTS, String(idx).padStart(3, '0') + '_' + url.replace(/[^\w]/g, '_').slice(0, 70) + '.png');
      try { await page.screenshot({ path: shot, fullPage: false }); rec.shot = path.basename(shot); } catch (e) {}
    }
    results.push(rec);
    console.log(`[${idx}/${routes.length}] ${ok ? '✓' : '✗'} ${String(data.textLen).padStart(6)}len r=${data.rows} ${url}${rec.reasons.length ? ' << ' + rec.reasons.join(',') : ''}`);
    await page.close();
  }
  await browser.close();

  const failList = results.filter(r => !r.ok);
  const withClientErr = results.filter(r => r.clientErrs.length > 0);
  const report = {
    time: new Date().toISOString(), base: BASE, total: results.length,
    pass: results.length - failList.length, failCount: failList.length,
    withClientErrCount: withClientErr.length,
    focus: results.find(r => r.url === '/amazon/sale/listing') || null,
    results, failList
  };
  const tag = FOCUS ? 'focus-' + FOCUS.replace(/[^\w]/g, '_') : '20261205';
  const outFile = path.join(OUT_DIR, `playwright-full-v3-${tag}.json`);
  fs.writeFileSync(outFile, JSON.stringify(report, null, 2));
  console.log(`\n=== 验收汇总 ===\n总路由=${report.total} 通过=${report.pass} 失败=${report.failCount} 含4xx=${report.withClientErrCount}`);
  console.log('失败列表:', failList.map(r => `${r.url}(${r.reasons.join('+')})`).join('\n  ') || '无');
  console.log('报告:', outFile);
}
main().catch(e => { console.error('FATAL:', e.message); process.exit(2); });
