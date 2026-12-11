import { chromium } from '/root/.nvm/versions/node/v22.22.3/lib/node_modules/playwright/index.mjs';
import fs from 'fs';
const BASE='http://43.143.28.153:8080';
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const browser=await chromium.launch({headless:true,executablePath:'/usr/bin/chromium',args:['--no-sandbox','--disable-dev-shm-usage']});
const ctx=await browser.newContext({viewport:{width:1700,height:1000}});
const lp=await ctx.newPage();
await lp.goto(BASE+'/login',{waitUntil:'domcontentloaded',timeout:25000}); await sleep(1200);
await lp.locator('button.mc-login-fab').click(); await sleep(900);
await lp.locator('input[placeholder="Account"]').fill('1');
await lp.locator('input[placeholder="Password"]').fill('1');
await lp.locator('button.tt-submit').click(); await sleep(3500);
await lp.close();

const page=await ctx.newPage();
const detail=[];
page.on('response',async resp=>{
  if(resp.url().includes('transactionReport/getDetailPage')){
    try{ detail.push(await resp.json()); }catch(e){}
  }
});
await page.goto(BASE+'/amazon/payment/transaction',{waitUntil:'domcontentloaded',timeout:30000});
try{await page.waitForLoadState('networkidle',{timeout:12000});}catch(e){}
await sleep(2000);
// 切到"交易明细表" tab
try{ await page.getByText('交易明细表',{exact:true}).click(); await sleep(1500); }catch(e){ console.log('tab click err',e.message); }
await sleep(2500);
try{await page.waitForLoadState('networkidle',{timeout:10000});}catch(e){}
await sleep(1500);
await page.screenshot({path:'/workspace/aec/outputs/verify-transaction-detail.png',fullPage:true});
console.log('=== 页面文本(前1200字) ===');
const txt=await page.evaluate(()=>document.body.innerText.replace(/\s+/g,' ').slice(0,1200));
console.log(txt);
console.log('=== getDetailPage 响应次数:',detail.length,'===');
if(detail.length){
  const d=detail[detail.length-1];
  console.log('code=',d.code,'total=',d.data?.total,'rows=',d.data?.list?.length);
  if(d.data?.list?.length) console.log('样例行=',JSON.stringify(d.data.list[0]));
}
fs.writeFileSync('/workspace/aec/outputs/verify-transaction-detail-api.json',JSON.stringify(detail,null,2));
await browser.close();
