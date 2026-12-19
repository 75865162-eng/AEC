import { chromium } from 'playwright';
import { execFileSync } from 'child_process';
const BASE='http://43.143.28.153:8080';
const SSH_PASS = process.env.AEC_SSH_PASS;
const ACC = process.env.ACCEPT_ACCOUNT, PWD = process.env.ACCEPT_PASSWORD;
const REDIS_PASSWORD = process.env.REDIS_PASSWORD;
if (!SSH_PASS || !ACC || !PWD || !REDIS_PASSWORD) {
  throw new Error('缺少环境变量：AEC_SSH_PASS / ACCEPT_ACCOUNT / ACCEPT_PASSWORD / REDIS_PASSWORD');
}
const shq = s => "'" + String(s).replace(/'/g, "'\\''") + "'";
// 用 REDISCLI_AUTH 传入密码，避免 -a 明文出现在命令行
const REDIS_EXEC = `sudo -n docker exec -e REDISCLI_AUTH=${shq(REDIS_PASSWORD)} wm-p0-redis redis-cli --no-auth-warning`;
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
function redis(cmd){
  try{
    return execFileSync('python3',['/tmp/px.py',cmd],{env:{...process.env,SSH_PASS},encoding:'utf8',timeout:30000}).trim();
  }catch(e){return 'ERR';}
}
const b=await chromium.launch({headless:true,executablePath:'/usr/bin/chromium',args:['--no-sandbox','--disable-dev-shm-usage']});
const ctx=await b.newContext({viewport:{width:1280,height:800}});
const p=await ctx.newPage();
await p.goto(BASE+'/login',{waitUntil:'domcontentloaded',timeout:30000});
await sleep(1200);
await p.locator('input').nth(0).fill(ACC);
await p.locator('input').nth(1).fill(PWD);
await p.locator('button').filter({hasText:'登录'}).first().click();
await sleep(3500);
const sid=await p.evaluate(()=>localStorage.getItem('jsessionid'));
const t0=Date.now();
console.log('LOGIN sid=',sid&&sid.slice(0,8));
// 立即查初始状态
console.log('[t=0] token_ttl=',redis(`${REDIS_EXEC} TTL 'login_tokens:${sid}' 2>/dev/null`),'ak=',redis(`${REDIS_EXEC} GET '1{web}' 2>/dev/null | cut -c1-40`));
await p.goto(BASE+'/home',{waitUntil:'domcontentloaded',timeout:30000});
await sleep(1000);
for(let i=1;i<=18;i++){
  await sleep(10000);
  const st=await p.evaluate(()=>({sid:localStorage.getItem('jsessionid'),path:location.pathname}));
  const el=(Date.now()-t0)/1000;
  const ttl=redis(`${REDIS_EXEC} TTL 'login_tokens:${sid}' 2>/dev/null`);
  const ak=redis(`${REDIS_EXEC} GET '1{web}' 2>/dev/null | sed 's/login_tokens://' | cut -c1-8`);
  console.log(`[t=${el}s] path=${st.path} browserSid=${st.sid&&st.sid.slice(0,8)} tokenTTL=${ttl} currentAK=${ak}`);
  if(st.path==='/login'||st.path==='/ssologin'||!st.sid){console.log('>>> DROPPED @',el,'s');break;}
}
await b.close();
