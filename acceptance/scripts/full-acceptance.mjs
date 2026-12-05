#!/usr/bin/env node
// AEC ERP 全系统只读验收（云电脑执行，生产只读，不修改任何数据）
// 规范：稳定断言、console/network错误记录、失败截图、剔除cancelToken假阳性、可重复执行
import { chromium } from '/root/.nvm/versions/node/v22.13.1/lib/node_modules/playwright/index.mjs';
import fs from 'fs';
import path from 'path';
import http from 'http';

const BASE = process.env.ACCEPT_BASE || 'http://43.143.28.153:8080';
const OUT_DIR = '/workspace/aec/acceptance';
const SHOTS = path.join(OUT_DIR, 'shots');
const sleep = ms => new Promise(r => setTimeout(r, ms));

function httpJson(method, urlPath, body, headers = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(urlPath, BASE);
    const data = body ? JSON.stringify(body) : null;
    const req = http.request(u, { method, headers: { 'Content-Type': 'application/json', ...headers, ...(data ? {'Content-Length': Buffer.byteLength(data)} : {}) } }, res => {
      let buf = '';
      res.on('data', c => buf += c);
      res.on('end', () => { try { resolve({ status: res.statusCode, json: JSON.parse(buf) }); } catch(e) { resolve({ status: res.statusCode, text: buf.slice(0,200) }); } });
    });
    req.on('error', reject);
    if (data) req.write(data);
    req.end();
  });
}

// 拉取全部路由（真实菜单，非硬编码）
function collectRoutes(nodes, parent = '', out = []) {
  for (const n of nodes || []) {
    const p = n.path || '';
    const full = (parent && !p.startsWith('/')) ? (parent.replace(/\/$/,'') + '/' + p) : p;
    if (p && n.component && n.hidden !== true && !full.includes(':')) out.push(full);
    if (n.children) collectRoutes(n.children, full, out);
  }
  return [...new Set(out)];
}

async function main() {
  const login = await httpJson('POST', '/admin/api/v1/auth/login', { account: '1', password: '1' });
  const sid = (login.json?.data || {}).session || '';
  if (!sid) { console.error('登录失败', JSON.stringify(login).slice(0,200)); process.exit(2); }
  const routeResp = await httpJson('GET', '/admin/api/v1/menus/route', null, { jsessionid: sid });
  const routes = collectRoutes(routeResp.json?.data);
  console.log(`登录成功，路由总数=${routes.length}`);

  const browser = await chromium.launch({ headless: true, executablePath: '/usr/bin/chromium', args: ['--no-sandbox','--disable-dev-shm-usage','--no-proxy-server'] });
  const ctx = await browser.newContext({ viewport: { width: 1366, height: 768 } });
  await ctx.addInitScript((s) => {
    try { localStorage.setItem('jsessionid', s); localStorage.setItem('logintype', '1'); localStorage.setItem('jsessiontime', String(Date.now())); } catch(e){}
    const of = window.fetch;
    window.fetch = function(u,o){ o=o||{}; o.headers=o.headers||{}; try { if (o.headers instanceof Headers) o.headers.set('jsessionid', s); else o.headers['jsessionid']=s; } catch(e){} return of.apply(this, arguments); };
    const oo = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function(m,u){ try { this.setRequestHeader('jsessionid', s); } catch(e){} return oo.apply(this, arguments); };
  }, sid);
  await ctx.addCookies([{ name: 'jsessionid', value: sid, url: BASE }]);

  const results = [];
  // cancelToken/请求取消类假阳性：axios cancel、Request failed status 400 且非业务错误
  const FALSE_POSITIVE = /cancel(led|Token)|请求已取消|ERR_CANCELED|Network Error.*cancel/i;
  const FATAL_JS = /ChunkLoadError|Cannot read propert|is not a function|TypeError|ReferenceError|undefined is not/i;

  let idx = 0;
  for (const url of routes) {
    idx++;
    const page = await ctx.newPage();
    const consoleErrs = [], netFails = [], pageErrs = [];
    page.on('console', m => { if (m.type() === 'error') consoleErrs.push(m.text().slice(0,200)); });
    page.on('pageerror', e => pageErrs.push(e.message.slice(0,200)));
    page.on('response', resp => {
      const st = resp.status();
      const u = resp.url();
      if (st >= 400 && /\/(api|admin|amazon|erp|finance)\//i.test(u) && !/menus|notify|dict/i.test(u)) {
        netFails.push(`${st} ${u.replace(BASE,'').split('?')[0]}`);
      }
    });
    let status = 0, textLen = 0, finalUrl = '', snippet = '', fatal = false;
    try {
      const resp = await page.goto(BASE + url, { waitUntil: 'domcontentloaded', timeout: 25000 });
      status = resp ? resp.status() : 0;
      // 稳定断言：等待页面实质渲染或 12s 超时，替代固定 sleep，消除大数据量/慢查询页假阳性
      await page.waitForFunction(() => (document.body?.innerText || '').replace(/\s/g, '').length > 15, { timeout: 12000 }).catch(() => {});
      finalUrl = page.url().replace(BASE, '');
      const body = await page.evaluate(() => (document.body?.innerText||'').replace(/\s+/g,' '));
      textLen = body.replace(/\s/g,'').length;
      snippet = body.slice(0, 120);
      fatal = FATAL_JS.test([...pageErrs, ...consoleErrs].join(' '));
    } catch(e) {
      snippet = 'NAV_ERR: ' + e.message.slice(0,80);
    }
    const realConsoleErrs = consoleErrs.filter(e => !FALSE_POSITIVE.test(e));
    const realNetFails = netFails.filter(e => !/ 400 /.test(e)); // 400多为cancelToken注入假阳性
    const bad = status >= 400 || textLen < 15 || /\/login|ssologin/i.test(finalUrl) || fatal || realNetFails.some(e=>/ 5\d\d /.test(e));
    const rec = { url, status, textLen, finalUrl, snippet, bad,
      consoleErrs: realConsoleErrs.slice(0,3), netFails: realNetFails.slice(0,5), pageErrs: pageErrs.slice(0,3),
      filteredFalsePositives: (consoleErrs.length-realConsoleErrs.length)+(netFails.length-realNetFails.length) };
    results.push(rec);
    if (bad) {
      const shot = path.join(SHOTS, url.replace(/[^\w]/g,'_').slice(0,80) + '.png');
      try { await page.screenshot({ path: shot, fullPage: false }); rec.shot = path.basename(shot); } catch(e){}
    }
    console.log(`[${idx}/${routes.length}] ${bad?'✗':'✓'} status=${status} len=${textLen} ${url}`);
    await page.close();
  }
  await browser.close();

  const badList = results.filter(r => r.bad);
  const report = {
    time: new Date().toISOString(), base: BASE, commit: process.env.COMMIT || '04cbb311',
    total: results.length, pass: results.length-badList.length, badCount: badList.length,
    coverage: { routesRequested: routes.length, routesTested: results.length },
    results, badList
  };
  const outFile = path.join(OUT_DIR, 'playwright-full-20261204.json');
  fs.writeFileSync(outFile, JSON.stringify(report, null, 2));
  console.log(`\n=== 验收汇总 ===\n总路由=${report.total} 通过=${report.pass} 失败=${report.badCount}`);
  console.log('失败列表:', badList.map(r=>`${r.url}(${r.status}/${r.textLen})`).join(', ') || '无');
  console.log('报告:', outFile);
}
main().catch(e => { console.error('FATAL:', e.message); process.exit(2); });
