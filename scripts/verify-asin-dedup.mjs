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

const page=await ctx.newPage();
const asins=['B0DW924GX9','B0DW8YYS25','B0DW934MNV'];
let target=null, reqHeaders=null;
page.on('request',r=>{ if(r.url().includes('/analysis/wideList')) reqHeaders=r.headers(); });
page.on('response',async r=>{
  if(r.url().includes('/analysis/wideList')){
    try{const j=await r.json(); if(!target) target=j;}catch(e){}
  }
});
await page.goto(BASE+'/amazon/listing/analysisWide',{waitUntil:'domcontentloaded',timeout:30000});
try{await page.waitForLoadState('networkidle',{timeout:12000});}catch(e){}
await sleep(4000);

const recs=target?.data?.records||[];
console.log('默认列表:',recs.length,'条, total:',target?.data?.total);
// 用户截图中这3个ASIN的美国站SKU
const targets={'B0DW924GX9':'W1-PQ7U-Z6HO','B0DW8YYS25':'Z8-TJ8K-QMXY','B0DW934MNV':'Q9-GP5B-GMX7'};
for(const [a,sku] of Object.entries(targets)){
  const hits=recs.filter(r=>r.asin===a);
  const us=hits.filter(r=>r.marketplaceid==='ATVPDKIKX0DER'||String(r.country).includes('美国')||r.marketplacename==='美国');
  console.log('ASIN',a,'-> 默认页命中',hits.length,'条(其中美国站',us.length,'条), sku:',[...new Set(hits.map(r=>r.sku))].join(','));
}
const key=r=>[r.groupid||'',r.marketplaceid||'',r.sku||''].join('|');
const m={}; recs.forEach(r=>{m[key(r)]=(m[key(r)]||0)+1;});
const dups=Object.entries(m).filter(([k,v])=>v>1);
console.log('默认列表重复SKU组:',dups.length);
if(dups.length) dups.slice(0,10).forEach(([k,v])=>console.log('  DUP',k,'x',v));
fs.writeFileSync('/workspace/aec/outputs/verify-asin-dedup-resp.json',JSON.stringify(target,null,2));
console.log('真实请求关键header:',JSON.stringify({authorization:(reqHeaders?.authorization||'').slice(0,20),lang:reqHeaders?.lang,tenant:reqHeaders?.tenant,'x-token':reqHeaders?.['x-token']}));
await page.screenshot({path:'/workspace/aec/outputs/verify-asin-dedup.png',fullPage:false});
await browser.close();
console.log('DONE');
