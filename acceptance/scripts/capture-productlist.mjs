#!/usr/bin/env node
// 捕获商品分析页 /amazon/sale/listing 的实际请求与响应体（只读，不改数据）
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

async function main() {
  const login = await req('POST', '/admin/api/v1/auth/login', { account: '1', password: '1' });
  const sid = (login.j?.data || {}).session || '';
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
  const page = await ctx.newPage();
  const captures = [];
  page.on('request', async r => {
    if (/productList|productInfo|sale\/listing|report\/product/i.test(r.url())) {
      captures.push({ phase: 'REQ', method: r.method(), url: r.url().replace(BASE, ''), postData: (r.postData() || '').slice(0, 2000) });
    }
  });
  page.on('response', async resp => {
    if (/productList|productInfo|report\/product/i.test(resp.url())) {
      let body = '';
      try { body = (await resp.text()).slice(0, 1500); } catch (e) { body = 'ERR:' + e.message; }
      captures.push({ phase: 'RESP', status: resp.status(), url: resp.url().replace(BASE, ''), body });
    }
  });
  page.on('pageerror', e => captures.push({ phase: 'PAGEERR', msg: (e.stack || e.message).slice(0, 600) }));

  await page.goto(BASE + '/amazon/sale/listing', { waitUntil: 'domcontentloaded', timeout: 30000 });
  await sleep(6000);
  // 尝试点击查询/搜索按钮触发数据加载
  const btns = await page.locator('button').allTextContents().catch(() => []);
  captures.push({ phase: 'BUTTONS', list: btns.slice(0, 30) });
  // 抓取表格数据迹象
  const probe = await page.evaluate(() => ({
    rows: document.querySelectorAll('table tbody tr, .el-table__body-wrapper tbody tr').length,
    textLen: (document.body?.innerText || '').replace(/\s/g, '').length,
    hasEmpty: /暂无数据|无数据|No Data/i.test(document.body?.innerText || ''),
    tail: (document.body?.innerText || '').replace(/\s+/g, ' ').slice(-300)
  }));
  captures.push({ phase: 'PROBE', ...probe });
  await browser.close();
  const out = '/workspace/aec/acceptance/productlist-capture.json';
  fs.writeFileSync(out, JSON.stringify(captures, null, 2));
  console.log(JSON.stringify(captures, null, 2));
}
main().catch(e => { console.error('FATAL', e.message); process.exit(2); });
