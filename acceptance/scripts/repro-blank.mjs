#!/usr/bin/env node
// 白屏复现/验证脚本：本地静态托管 dist，用全新浏览器上下文检测 TDZ 等致命 JS 错误与正文渲染
// 用法: node repro-blank.mjs <baseUrl> <label>
import { chromium } from '/root/.nvm/versions/node/v22.22.3/lib/node_modules/playwright/index.mjs';
import fs from 'fs';

const BASE = process.argv[2] || 'http://127.0.0.1:8899';
const LABEL = process.argv[3] || 'local';
const OUT = `/workspace/aec/acceptance/repro-${LABEL}.json`;

const browser = await chromium.launch({ headless: true, executablePath: '/usr/bin/chromium', args: ['--no-sandbox', '--disable-dev-shm-usage', '--no-proxy-server'] });
const ctx = await browser.newContext({ viewport: { width: 1366, height: 768 } });
const page = await ctx.newPage();
const pageErrs = [], consoleErrs = [], netFails = [];
page.on('pageerror', e => pageErrs.push(e.message.slice(0, 300)));
page.on('console', m => { if (m.type() === 'error') consoleErrs.push(m.text().slice(0, 300)); });
page.on('response', r => { if (r.status() >= 400) netFails.push(`${r.status()} ${r.url().replace(BASE, '').split('?')[0]}`); });

let status = 0, textLen = 0, htmlLen = 0, appHtmlLen = 0;
try {
  const resp = await page.goto(BASE + '/', { waitUntil: 'domcontentloaded', timeout: 30000 });
  status = resp?.status() || 0;
  await page.waitForTimeout(2500);
  const dom = await page.evaluate(() => ({
    textLen: (document.body?.innerText || '').replace(/\s/g, '').length,
    htmlLen: (document.body?.innerHTML || '').length,
    appHtmlLen: (document.getElementById('app')?.innerHTML || '').length,
    title: document.title
  }));
  textLen = dom.textLen; htmlLen = dom.htmlLen; appHtmlLen = dom.appHtmlLen;
  console.log('TITLE:', dom.title);
} catch (e) {
  pageErrs.push('GOTO_EXCEPTION: ' + e.message.slice(0, 200));
}

const fatal = pageErrs.filter(e => /Cannot access|before initialization|ChunkLoadError|is not defined|TypeError|ReferenceError/i.test(e));
const verdict = (status === 200 && textLen > 15 && fatal.length === 0) ? 'PASS' : 'FAIL';
const result = { base: BASE, label: LABEL, status, textLen, htmlLen, appHtmlLen, pageErrs, consoleErrs, netFails, fatal, verdict };
fs.writeFileSync(OUT, JSON.stringify(result, null, 2));
console.log('=== RESULT ===');
console.log(JSON.stringify(result, null, 2));
await browser.close();
process.exit(verdict === 'PASS' ? 0 : 1);
