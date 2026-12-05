#!/usr/bin/env node
// 精确捕获商品分析页所有 4xx 请求的完整信息（url/method/postData/响应体）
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
  const reqMap = new Map();
  const bad = [];
  page.on('request', r => reqMap.set(r, { method: r.method(), url: r.url().replace(BASE, ''), postData: (r.postData() || '').slice(0, 500) }));
  page.on('response', async resp => {
    const st = resp.status();
    if (st >= 400) {
      const meta = reqMap.get(resp.request()) || { method: resp.request().method(), url: resp.url().replace(BASE, ''), postData: (resp.request().postData() || '').slice(0, 500) };
      let body = ''; try { body = (await resp.text()).slice(0, 800); } catch (e) { body = 'ERR'; }
      bad.push({ status: st, ...meta, body });
    }
  });
  await page.goto(BASE + '/amazon/sale/listing', { waitUntil: 'domcontentloaded', timeout: 30000 });
  await sleep(7000);
  await browser.close();
  const out = '/workspace/aec/acceptance/productlist-all400.json';
  fs.writeFileSync(out, JSON.stringify(bad, null, 2));
  console.log('4xx数量=', bad.length);
  bad.forEach((b, i) => console.log(`\n[${i + 1}] HTTP ${b.status} ${b.method} ${b.url}\n  postData=${b.postData}\n  body=${b.body}`));
}
main().catch(e => { console.error('FATAL', e.message); process.exit(2); });
