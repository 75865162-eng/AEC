#!/usr/bin/env node
// 真实前端点击验收：产品英文名 + 补货淡旺季影响因子
import { chromium } from '/root/.nvm/versions/node/v22.22.3/lib/node_modules/playwright/index.mjs';
import fs from 'fs';
const BASE = 'http://43.143.28.153:8080';
const OUT = '/workspace/aec/outputs/acc-season-enname.json';
const sleep = ms => new Promise(r => setTimeout(r, ms));

const browser = await chromium.launch({ headless: true, executablePath: '/usr/bin/chromium', args: ['--no-sandbox', '--disable-dev-shm-usage', '--no-proxy-server'] });
const ctx = await browser.newContext({ viewport: { width: 1680, height: 950 } });

const lr = await fetch(BASE + '/admin/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ account: '1', password: '1' }) });
const sid = ((await lr.json()).data || {}).session || '';
if (!sid) { console.log('LOGIN FAILED'); process.exit(2); }
await ctx.addInitScript((s) => {
  try { localStorage.setItem('jsessionid', s); localStorage.setItem('logintype', '1'); localStorage.setItem('jsessiontime', String(Date.now())); } catch (e) {}
  const of = window.fetch; window.fetch = function (u, o) { o = o || {}; o.headers = o.headers || {}; try { if (o.headers instanceof Headers) o.headers.set('jsessionid', s); else o.headers['jsessionid'] = s; } catch (e) {} return of.apply(this, arguments); };
  const oo = XMLHttpRequest.prototype.open; XMLHttpRequest.prototype.open = function (m, u) { try { this.setRequestHeader('jsessionid', s); } catch (e) {} return oo.apply(this, arguments); };
}, sid);
await ctx.addCookies([{ name: 'jsessionid', value: sid, url: BASE }]);

const results = [];
const pageErrors = [];
function log(name, ok, detail) { results.push({ name, ok: !!ok, detail: detail || '' }); console.log((ok ? 'PASS ' : 'FAIL ') + name + (detail ? ' | ' + detail : '')); }

async function newPage() {
  const p = await ctx.newPage();
  p.on('pageerror', e => pageErrors.push(String(e.message || e)));
  return p;
}

// ---- 找一个真实产品 id / sku ----
let material = null;
try {
  const r = await fetch(BASE + '/erp/api/v1/material/list', { method: 'POST', headers: { 'Content-Type': 'application/json', jsessionid: sid }, body: JSON.stringify({ currentpage: 1, pagesize: 5 }) });
  const j = await r.json();
  const recs = (j.data && (j.data.records || j.data.list)) || [];
  if (recs.length) material = recs[0];
  console.log('PICK MATERIAL:', material ? JSON.stringify({ id: material.id, sku: material.sku, name: material.name }) : 'NONE', 'total=', j.data && j.data.total);
} catch (e) { console.log('pickMaterial err', String(e)); }

// ================= 验收1：英文名编辑 + 保存 + 回显 =================
const EN_NAME = 'AutoTest English Name';
if (material && material.id) {
  const p = await newPage();
  try {
    await p.goto(BASE + '/localproduct/editinfo?details=' + encodeURIComponent(material.id) + '&type=product', { waitUntil: 'domcontentloaded', timeout: 40000 });
    await sleep(4000);
    // 英文名标签
    const labelCnt = await p.getByText('英文名', { exact: true }).count();
    log('产品编辑页出现"英文名"字段', labelCnt > 0, 'labelCount=' + labelCnt);
    // 定位英文名输入框：label 后面的 input
    let enInput = null;
    try {
      enInput = p.getByText('英文名', { exact: true }).first().locator('xpath=ancestor::div[contains(@class,"el-form-item")]//input').first();
    } catch (e) {}
    if (!(enInput && await enInput.count())) {
      // 备用：placeholder
      enInput = p.locator('input[placeholder="产品英文名"]').first();
    }
    const inputCnt = await enInput.count();
    log('英文名输入框可定位', inputCnt > 0, 'inputCount=' + inputCnt);
    if (inputCnt > 0) {
      await enInput.fill(EN_NAME);
      const filled = await enInput.inputValue();
      log('英文名输入框可填写', filled === EN_NAME, 'value=' + filled);
      // 点击保存（页面底部保存按钮）
      let saved = false;
      for (const txt of ['保存', '提交']) {
        try {
          const btn = p.getByRole('button', { name: txt, exact: true }).last();
          if (await btn.count()) { await btn.click(); saved = true; break; }
        } catch (e) {}
      }
      log('点击保存按钮', saved);
      await sleep(3000);
      // 重新加载确认回显
      await p.reload({ waitUntil: 'domcontentloaded', timeout: 40000 });
      await sleep(4000);
      let echoInput = p.locator('input[placeholder="产品英文名"]').first();
      const echoVal = (await echoInput.count()) ? await echoInput.inputValue() : '';
      log('英文名保存后回显正确', echoVal === EN_NAME, 'echo=' + echoVal);
    }
  } catch (e) { log('英文名验收异常', false, String(e)); }
  await p.close();
} else {
  log('英文名验收-找到真实产品', false, '无产品数据');
}

// ================= 验收2：补货规则影响因子 + 重新计算 + 预估月销量列 =================
{
  const p = await newPage();
  try {
    await p.goto(BASE + '/amazon/sales/replenish', { waitUntil: 'domcontentloaded', timeout: 40000 });
    await sleep(4500);
    const bodyTxt = await p.locator('body').innerText();
    log('补货建议页加载(非白屏)', bodyTxt.includes('补货') || bodyTxt.includes('建议'), 'len=' + bodyTxt.length);

    // 打开补货规则
    const ruleBtn = p.getByRole('button', { name: /补货规则/ }).first();
    log('补货规则按钮存在', await ruleBtn.count() > 0);
    if (await ruleBtn.count()) {
      await ruleBtn.click();
      await sleep(2000);
      // 影响因子 Tab
      const tab = p.getByText('影响因子', { exact: true }).first();
      log('影响因子Tab存在', await tab.count() > 0);
      if (await tab.count()) {
        await tab.click();
        await sleep(1500);
        const sw = await p.getByText('启用淡旺季因子', { exact: true }).count();
        log('影响因子Tab-启用开关存在', sw > 0);
        const slider = await p.locator('.el-slider').count();
        log('影响因子Tab-强度滑块存在', slider > 0, 'slider=' + slider);
        // 保存配置（弹窗底部保存按钮）
      }
    }
    // 关闭弹窗（若有），点重新计算
    try { await p.getByRole('button', { name: '取消', exact: true }).last().click(); await sleep(800); } catch (e) {}
    const calcBtn = p.getByRole('button', { name: /重新计算/ }).first();
    log('重新计算按钮存在', await calcBtn.count() > 0);
    if (await calcBtn.count()) {
      await calcBtn.click();
      await sleep(12000);
    }
    // 预估月销量列（列设置里默认可见）
    const forecastCol = await p.getByText('预估月销量', { exact: true }).count();
    log('补货列表出现"预估月销量"列', forecastCol > 0, 'count=' + forecastCol);
  } catch (e) { log('补货验收异常', false, String(e)); }
  await p.close();
}

log('页面零JS错误', pageErrors.length === 0, pageErrors.slice(0, 5).join(' || '));

fs.writeFileSync(OUT, JSON.stringify({ time: new Date().toISOString(), material: material ? { id: material.id, sku: material.sku } : null, results, pageErrors }, null, 2));
console.log('\n=== SUMMARY ===');
console.log('PASS', results.filter(r => r.ok).length, 'FAIL', results.filter(r => !r.ok).length);
await browser.close();
