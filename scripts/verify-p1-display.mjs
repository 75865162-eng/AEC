import { chromium } from '/root/.nvm/versions/node/v22.22.3/lib/node_modules/playwright/index.mjs';
import fs from 'fs';
const BASE='http://43.143.28.153:8080';
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const browser=await chromium.launch({headless:true,executablePath:'/usr/bin/chromium',args:['--no-sandbox','--disable-dev-shm-usage']});
const ctx=await browser.newContext({viewport:{width:1920,height:1080}});
const lp=await ctx.newPage();
await lp.goto(BASE+'/login',{waitUntil:'domcontentloaded',timeout:30000}); await sleep(1200);
try{await lp.locator('button.mc-login-fab').click({timeout:3000});await sleep(700);}catch(_){}
await lp.locator('input[placeholder="Account"]').fill('1');
await lp.locator('input[placeholder="Password"]').fill('1');
await lp.locator('button.tt-submit').click(); await sleep(4000);
await lp.close();

async function verify(name, route, apiMatch){
  const page=await ctx.newPage();
  let resp=null;
  page.on('response',async r=>{ if(r.url().includes(apiMatch)){ try{const j=await r.json(); if(!resp)resp=j;}catch(e){} } });
  await page.goto(BASE+route,{waitUntil:'domcontentloaded',timeout:30000});
  try{await page.waitForLoadState('networkidle',{timeout:12000});}catch(e){}
  await sleep(3500);
  const data=resp?.data||[];
  console.log('\n===',name,'===');
  console.log('API行数:',Array.isArray(data)?data.length:'non-array', 'total:',resp?.data?.total||'-');
  const rows=Array.isArray(data)?data:[];
  // 站点格式检查
  const sites=[...new Set(rows.map(r=>r.market||r.marketplacename||''))].filter(Boolean).slice(0,8);
  console.log('market字段样例:',sites.join(','));
  const shops=[...new Set(rows.map(r=>r.shopName||r.groupname||''))].filter(Boolean).slice(0,5);
  console.log('shopName字段样例:',shops.join(','));
  const imgCnt=rows.filter(r=>r.image).length;
  console.log('带image行数:',imgCnt,'/',rows.length);
  const confBasis=rows.find(r=>r.confidenceBasis);
  console.log('confidenceBasis样例:',confBasis?String(confBasis.confidenceBasis).slice(0,90):'（无）');
  // DOM检查：图片列/排序图标/问号
  const imgCells=await page.locator('.el-table img, .el-image img').count();
  const sortables=await page.locator('th .caret-wrapper, th.is-sortable').count();
  const helps=await page.locator('.conf-help, .el-tooltip').count();
  console.log('DOM: 图片元素',imgCells,'可排序列',sortables,'tooltip/问号',helps);
  await page.screenshot({path:`/workspace/aec/outputs/verify-${name}.png`,fullPage:false});
  await page.close();
  return rows;
}

const strat=await verify('p1-strategy','/amazon/profit/strategy','/strategy/health');
const seas=await verify('p1-seasonality','/amazon/profit/seasonality','/strategy/forecasts');
fs.writeFileSync('/workspace/aec/outputs/verify-p1-strategy-resp.json',JSON.stringify(strat,null,2));
fs.writeFileSync('/workspace/aec/outputs/verify-p1-seasonality-resp.json',JSON.stringify(seas,null,2));
await browser.close();
console.log('\nDONE');
