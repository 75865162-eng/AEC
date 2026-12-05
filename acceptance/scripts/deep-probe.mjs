#!/usr/bin/env node
// 深挖：/sys/notify 真实内容 + 两个 500 接口响应体（只读）
import { chromium } from '/root/.nvm/versions/node/v22.22.3/lib/node_modules/playwright/index.mjs';
import http from 'http';
import fs from 'fs';
const BASE = 'http://43.143.28.153:8080';
function req(method, p, body, headers = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(p, BASE); const d = body ? JSON.stringify(body) : null;
    const r = http.request(u, { method, headers: { 'Content-Type': 'application/json', ...headers, ...(d ? { 'Content-Length': Buffer.byteLength(d) } : {}) } }, x => {
      let b = ''; x.on('data', c => b += c); x.on('end', () => { try { resolve({ s: x.statusCode, j: JSON.parse(b) }); } catch (e) { resolve({ s: x.statusCode, t: b.slice(0, 300) }); } });
    }); r.on('error', reject); if (d) r.write(d); r.end();
  });
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function probePage(ctx, url, captures) {
  const page = await ctx.newPage();
  const errs = [];
  page.on('pageerror', e => errs.push((e.message || '').slice(0, 300)));
  page.on('response', async resp => {
    if (resp.status() >= 500) {
      let body = ''; try { body = (await resp.text()).slice(0, 600); } catch (e) { body = 'ERR'; }
      captures.push({ page: url, status: resp.status(), api: resp.url().replace(BASE, ''), body });
    }
  });
  await page.goto(BASE + url, { waitUntil: 'domcontentloaded', timeout: 30000 });
  await sleep(5000);
  const p = await page.evaluate(() => ({
    textLen: (document.body?.innerText || '').replace(/\s/g, '').length,
    full: (document.body?.innerText || '').replace(/\s+/g, ' ').slice(0, 500),
    tables: document.querySelectorAll('table,.el-table').length,
    rows: document.querySelectorAll('table tbody tr,.el-table__body-wrapper tbody tr').length
  }));
  captures.push({ page: url, probe: p, pageErrs: errs.slice(0, 4) });
  await page.close();
}
async function main() {
  const login = await req('POST', '/admin/api/v1/auth/login', { account: '1', password: '1' });
  const sid = (login.j?.data || {}).session || '';
  const browser = await chromium.launch({ headless: true, executablePath: '/usr/bin/chromium', args: ['--no-sandbox', '--disable-dev-shm-usage', '--no-proxy-server'] });
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  await ctx.addInitScript((s) => {
    try { localStorage.setItem('jsessionid', s); localStorage.setItem('logintype', '1'); localStorage.setItem('jsessiontime', String(Date.now())); } catch (e) {}
    const of = window.fetch; window.fetch = function (u, o) { o = o || {}; o.headers = o.headers || {}; try { if (o.headers instanceof Headers) o.headers.set('jsessionid', s); else o.headers['jsessionid'] = s; } catch (e) {} return of.apply(this, arguments); };
    const oo = XMLHttpRequest.prototype.open; XMLHttpRequest.prototype.open = function (m, u) { try { this.setRequestHeader('jsessionid', s); } catch (e) {} return oo.apply(this, arguments); };
  }, sid);
  await ctx.addCookies([{ name: 'jsessionid', value: sid, url: BASE }]);
  const captures = [];
  for (const u of ['/sys/notify', '/amazon/manager', '/sys/movedata']) await probePage(ctx, u, captures);
  await browser.close();
  const out = '/workspace/aec/acceptance/deep-probe.json';
  fs.writeFileSync(out, JSON.stringify(captures, null, 2));
  console.log(JSON.stringify(captures, null, 2));
}
main().catch(e => { console.error('FATAL', e.message); process.exit(2); });
