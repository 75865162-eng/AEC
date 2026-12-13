#!/usr/bin/env node
// DHC 补录闭环真实验证：补录一条 -> OPEN 减一 -> 复检不复发，然后精确回退
import fs from 'fs';
const BASE = 'http://43.143.28.153:8080';
const OUT = '/workspace/aec/outputs/verify-dq-repair-20261213.json';
const sleep = ms => new Promise(r => setTimeout(r, ms));

const lr = await fetch(BASE + '/admin/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ account: '1', password: '1' }) });
const sid = (((await lr.json()).data || {}).session || '');
if (!sid) { console.log('LOGIN FAILED'); process.exit(2); }
const H = { 'Content-Type': 'application/json', jsessionid: sid };
async function api(path, opt = {}) {
  const r = await fetch(BASE + path, { method: opt.method || 'GET', headers: H, body: opt.body ? JSON.stringify(opt.body) : undefined });
  let j; try { j = await r.json(); } catch (e) { j = { parseError: true }; }
  return { status: r.status, j };
}
function data(r) { return (r.j && r.j.data !== undefined) ? r.j.data : r.j; }

const result = { ts: new Date().toISOString(), steps: [] };
function rec(name, ok, detail) { result.steps.push({ name, ok: !!ok, detail }); console.log((ok?'PASS ':'FAIL ')+name+(detail?' | '+detail:'')); }

const MISSING_ID = '102184196314784551';
// 真实来源三元组（来自 t_orders_report 真实订单，非编造）
const VALUES = { sku: 'B8-R2KJ-DIAR', asin: 'B0786G7V6C', marketplaceid: 'ATVPDKIKX0DER' };

// 1) 定位该 issue
let r = await api('/amazon/api/v1/dq/issues?issueStatus=OPEN&keyword=' + MISSING_ID + '&limit=50');
let issues = data(r) || [];
let issue = issues.find(x => x.ruleCode === 'PRODUCT_KEY_MISSING' && String(x.objectId) === MISSING_ID);
if (!issue) { r = await api('/amazon/api/v1/dq/issues?keyword=' + MISSING_ID + '&limit=50'); issues = data(r)||[]; issue = issues.find(x => x.ruleCode==='PRODUCT_KEY_MISSING' && String(x.objectId)===MISSING_ID); }
rec('定位到目标真实问题', !!issue, issue ? ('key='+issue.issueKey+' status='+issue.issueStatus) : 'NOT FOUND');
if (!issue) { fs.writeFileSync(OUT, JSON.stringify(result,null,2)); process.exit(3); }
const IKEY = issue.issueKey;
result.issueKey = IKEY;
result.valuesUsed = VALUES;

// 2) OPEN 基线
r = await api('/amazon/api/v1/dq/overview');
const ov0 = data(r) || {};
result.openBefore = ov0.openIssues;
console.log('OPEN before =', ov0.openIssues);

// 3) 补录审计基线
r = await api('/amazon/api/v1/dq/repair-log?issueKey=' + encodeURIComponent(IKEY));
result.auditBefore = (data(r)||[]).length;

// 4) 执行补录
r = await api('/amazon/api/v1/dq/repair?issueKey=' + encodeURIComponent(IKEY) + '&operator=autoverify', { method: 'POST', body: VALUES });
const rep = data(r) || {};
result.repairResult = rep;
rec('补录接口返回成功', rep.ok === true, JSON.stringify(rep).slice(0,300));

// 5) OPEN 减一
await sleep(400);
r = await api('/amazon/api/v1/dq/overview');
const ov1 = data(r) || {};
result.openAfter = ov1.openIssues;
rec('补录一条后 OPEN 减一', Number(ov1.openIssues) === Number(ov0.openIssues) - 1, ov0.openIssues+' -> '+ov1.openIssues);

// 6) 该问题变 RESOLVED + 审计留痕
r = await api('/amazon/api/v1/dq/issues?keyword=' + MISSING_ID + '&limit=50');
issues = data(r)||[];
const issue2 = issues.find(x => x.issueKey === IKEY);
rec('该问题状态变 RESOLVED', issue2 && issue2.issueStatus === 'RESOLVED', issue2 ? issue2.issueStatus : 'not found');
r = await api('/amazon/api/v1/dq/repair-log?issueKey=' + encodeURIComponent(IKEY));
const logs = data(r)||[];
result.auditAfter = logs.length;
rec('补录审计留痕已写入', logs.length > result.auditBefore, logs.length+' rows');

// 7) 复检：重新扫描，该问题不应复发为 OPEN
r = await api('/amazon/api/v1/dq/scan?scanType=INCREMENTAL&ruleCode=PRODUCT_KEY_MISSING');
result.rescan = data(r)||{};
await sleep(400);
r = await api('/amazon/api/v1/dq/issues?keyword=' + MISSING_ID + '&limit=50');
issues = data(r)||[];
const issue3 = issues.find(x => x.issueKey === IKEY);
rec('复检后问题不再复发(保持RESOLVED)', !issue3 || issue3.issueStatus === 'RESOLVED', issue3 ? issue3.issueStatus : 'absent');

fs.writeFileSync(OUT, JSON.stringify(result, null, 2));
console.log('WROTE', OUT);
console.log('!!! 修改尚未回退，issueKey=', IKEY);
