import { chromium } from '/root/.nvm/versions/node/v22.22.3/lib/node_modules/playwright/index.mjs';
import fs from 'fs';

const BASE = 'http://43.143.28.153:8080';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const OUT = '/workspace/aec/outputs';
const results = [];

const browser = await chromium.launch({ headless: true, executablePath: '/usr/bin/chromium', args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const ctx = await browser.newContext({ viewport: { width: 1920, height: 1080 } });

// 登录
const lp = await ctx.newPage();
await lp.goto(BASE + '/login', { waitUntil: 'domcontentloaded', timeout: 30000 }); await sleep(1200);
try { await lp.locator('button.mc-login-fab').click({ timeout: 3000 }); await sleep(700); } catch (_) {}
await lp.locator('input[placeholder="Account"]').fill('1');
await lp.locator('input[placeholder="Password"]').fill('1');
await lp.locator('button.tt-submit').click(); await sleep(4000);
await lp.close();

async function newPage() {
  const p = await ctx.newPage();
  return p;
}

// 1) 菜单改名：读取菜单接口，检查 id=98 名称为"本地产品"
{
  const p = await newPage();
  let menuResp = null;
  p.on('response', async r => {
    if (r.url().includes('menus/route')) {
      try { const j = await r.json(); menuResp = j; } catch (_) {}
    }
  });
  await p.goto(BASE + '/', { waitUntil: 'domcontentloaded', timeout: 30000 });
  try { await p.waitForLoadState('networkidle', { timeout: 10000 }); } catch (_) {}
  await sleep(2500);
  // DOM 中查找菜单文案
  const bodyText = await p.locator('body').innerText();
  const hasLocal = bodyText.includes('本地产品');
  const hasOld = bodyText.includes('产品管理');
  let apiLocal = null, apiOld = null;
  if (menuResp) {
    const s = JSON.stringify(menuResp);
    apiLocal = s.includes('本地产品'); apiOld = s.includes('产品管理');
  }
  results.push({ item: '1-菜单改名', dom_has_本地产品: hasLocal, dom_has_产品管理: hasOld, api_has_本地产品: apiLocal, api_has_产品管理: apiOld, pass: apiLocal === true && apiOld === false });
  await p.screenshot({ path: `${OUT}/v5-1-menu.png` });
  await p.close();
}

// 2) 产品列表页删除"生效日期"列 + 条码保留
{
  const p = await newPage();
  await p.goto(BASE + '/erp/product/localproduct', { waitUntil: 'domcontentloaded', timeout: 30000 });
  try { await p.waitForLoadState('networkidle', { timeout: 12000 }); } catch (_) {}
  await sleep(3500);
  const headers = await p.locator('.el-table th').allInnerTexts();
  const hasEffDate = headers.some(h => h.includes('生效日期'));
  const hasBarcode = (await p.locator('body').innerText()).includes('条码:');
  results.push({ item: '2-删生效日期列', headers: headers.map(h => h.trim()).filter(Boolean).slice(0, 20), has_生效日期列: hasEffDate, 条码保留: hasBarcode, pass: !hasEffDate });
  await p.screenshot({ path: `${OUT}/v5-2-list.png` });
  await p.close();
}

// 3+4) 产品详情页：工作簿默认可见(区域1-5) + 旺季柱状图
{
  const p = await newPage();
  await p.goto(BASE + '/erp/product/localproduct', { waitUntil: 'domcontentloaded', timeout: 30000 });
  try { await p.waitForLoadState('networkidle', { timeout: 12000 }); } catch (_) {}
  await sleep(3000);
  // 点击第一行进入详情（点击 SKU 列）
  const skuCell = p.locator('.el-table tbody tr td').filter({ hasText: /[A-Z0-9]{6,}/ }).first();
  let entered = false;
  try { await skuCell.click({ timeout: 4000 }); entered = true; } catch (_) {}
  if (!entered) {
    try { await p.locator('.el-table tbody tr').first().dblclick({ timeout: 4000 }); entered = true; } catch (_) {}
  }
  await sleep(3500);
  // 可能在详情页或弹窗
  const detailText = await p.locator('body').innerText();
  const hasWorkbook = detailText.includes('商品详情工作簿');
  const areas = ['区域 1：利润试算', '区域 2：竞品分析', '区域 3：供应商报价', '区域 4：产品改进点', '区域 5：关键词'].filter(a => detailText.includes(a));
  const hasEmpty = detailText.includes('暂无数据');
  // 柱状图 canvas（echarts）
  const chartCanvas = await p.locator('.wbv-season-chart canvas, .wbv-season-chart div[_echarts_instance_]').count();
  results.push({ item: '3+4-工作簿默认可见与柱状图', entered_detail: entered, url: p.url(), has_工作簿: hasWorkbook, 可见区域: areas, 有空占位: hasEmpty, 旺季柱状图canvas数: chartCanvas, pass: hasWorkbook && areas.length >= 4 && chartCanvas >= 1 });
  await p.screenshot({ path: `${OUT}/v5-3-detail.png`, fullPage: true });
  await p.close();
}

// 5) P1 两页国家选择器 + 后端按国家过滤
for (const [name, route, apiMatch] of [['5a-商品策略中心', '/amazon/profit/strategy', '/strategy/health'], ['5b-季节预测中心', '/amazon/profit/seasonality', '/strategy/forecasts']]) {
  const p = await newPage();
  let apiRows = null;
  p.on('response', async r => {
    if (r.url().includes(apiMatch)) { try { const j = await r.json(); apiRows = j; } catch (_) {} }
  });
  await p.goto(BASE + route, { waitUntil: 'domcontentloaded', timeout: 30000 });
  try { await p.waitForLoadState('networkidle', { timeout: 12000 }); } catch (_) {}
  await sleep(3500);
  const bodyText = await p.locator('body').innerText();
  const hasCountryLabel = await p.locator('.el-form-item__label').allInnerTexts().then(a => a.some(x => x.includes('国家')));
  // 国家选择器组件：下拉/输入框
  const marketWidget = await p.locator('.el-form-item:has-text("国家")').count();
  // 切换国家测试：选一个具体站点，观察请求参数
  let filterWorks = null, reqWithMarket = null;
  try {
    const target = p.locator('.el-form-item:has-text("国家") .el-select, .el-form-item:has-text("国家") input').first();
    if (await target.count()) {
      p.on('request', req => { if (req.url().includes(apiMatch)) reqWithMarket = req.url(); });
      await target.click({ timeout: 3000 }); await sleep(500);
      const opt = p.locator('.el-select-dropdown__item').filter({ hasText: /美国|德国|英国|日本|US|DE|UK/ }).first();
      if (await opt.count()) { await opt.click({ timeout: 3000 }); await sleep(3000); }
    }
  } catch (_) {}
  if (reqWithMarket) filterWorks = reqWithMarket.includes('marketplaceid=') && !reqWithMarket.endsWith('marketplaceid=');
  const rows = Array.isArray(apiRows?.data) ? apiRows.data : [];
  results.push({ item: name, has_国家标签: hasCountryLabel, 国家组件数: marketWidget, 切换后请求带marketplaceid: filterWorks, 请求URL样例: reqWithMarket ? reqWithMarket.split('?')[1] : null, API行数: rows.length, pass: hasCountryLabel && marketWidget >= 1 });
  await p.screenshot({ path: `${OUT}/v5-${name}.png` });
  await p.close();
}

fs.writeFileSync(`${OUT}/verify-5changes-result.json`, JSON.stringify(results, null, 2));
await browser.close();
console.log('\n========== 5 项改动验收结果 ==========');
for (const r of results) console.log((r.pass ? 'PASS' : 'FAIL'), JSON.stringify(r, null, 0));
console.log('\nDONE');
