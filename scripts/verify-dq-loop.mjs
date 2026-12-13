#!/usr/bin/env node
// DHC 四规则启用 + 扫描 + 补录闭环真实验证（生产）
import fs from 'fs';
const BASE = 'http://43.143.28.153:8080';
const OUT = '/workspace/aec/outputs/verify-dq-loop-20261213.json';
const sleep = ms => new Promise(r => setTimeout(r, ms));

const lr = await fetch(BASE + '/admin/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ account: '1', password: '1' }) });
const lj = await lr.json();
const sid = ((lj.data || {}).session || '');
if (!sid) { console.log('LOGIN FAILED', JSON.stringify(lj).slice(0,200)); process.exit(2); }
const H = { 'Content-Type': 'application/json', jsessionid: sid };
async function api(path, opt = {}) {
  const r = await fetch(BASE + path, { method: opt.method || 'GET', headers: H, body: opt.body ? JSON.stringify(opt.body) : undefined });
  let j; try { j = await r.json(); } catch (e) { j = { parseError: true }; }
  return { status: r.status, j };
}
function data(r) { return (r.j && r.j.data !== undefined) ? r.j.data : r.j; }

const result = { ts: new Date().toISOString(), steps: [] };
function rec(name, ok, detail) { result.steps.push({ name, ok: !!ok, detail }); console.log((ok?'PASS ':'FAIL ')+name+(detail?' | '+detail:'')); }

// 1) 四条规则 enabled
let r = await api('/amazon/api/v1/dq/rules');
const rules = data(r) || [];
const four = ['PRODUCT_KEY_MISSING','PROFIT_COST_MISSING','SEASON_WEIGHT_RANGE','AD_REPORT_STALE'];
const ruleState = four.map(c => { const x = rules.find(y => y.ruleCode === c); return { code: c, enabled: x ? x.enabled : null, sqlHead: x ? String(x.checkSql).slice(0,60) : null }; });
rec('四条规则均 enabled=1', ruleState.every(x => x.enabled === 1), JSON.stringify(ruleState));
result.ruleState = ruleState;

// 2) overview 基线
r = await api('/amazon/api/v1/dq/overview');
const ov0 = data(r) || {};
rec('overview 可读', r.status === 200 && ov0.totalIssues !== undefined, 'total='+ov0.totalIssues+' open='+ov0.openIssues);
result.overviewBefore = { total: ov0.totalIssues, open: ov0.openIssues, p0: ov0.p0Issues };

// 3) 问题基线按规则
r = await api('/amazon/api/v1/dq/issues?issueStatus=OPEN&limit=500');
const issuesBefore = data(r) || [];
const cntByRule = (arr) => arr.reduce((m,x)=>{m[x.ruleCode]=(m[x.ruleCode]||0)+1;return m;},{});
result.issuesBeforeByRule = cntByRule(issuesBefore);
console.log('before by rule:', JSON.stringify(result.issuesBeforeByRule));

// 4) 全量扫描
r = await api('/amazon/api/v1/dq/scan?scanType=ALL');
const scan = data(r) || {};
result.scan = scan;
console.log('scan result:', JSON.stringify(scan));
rec('扫描 4 条规则全部成功(0失败)', scan.rulesRan === 4 && scan.rulesFailed === 0, 'ran='+scan.rulesRan+' failed='+scan.rulesFailed+' failedRules='+JSON.stringify(scan.failedRules||[]));
rec('扫描发现新增问题', scan.issuesFound > 0, 'issuesFound='+scan.issuesFound);

// 5) 扫描后 overview
await sleep(500);
r = await api('/amazon/api/v1/dq/overview');
const ov1 = data(r) || {};
result.overviewAfter = { total: ov1.totalIssues, open: ov1.openIssues, p0: ov1.p0Issues };
rec('扫描后问题总数上升', Number(ov1.totalIssues) >= Number(ov0.totalIssues), ov0.totalIssues+' -> '+ov1.totalIssues);

// 6) 扫描后 PRODUCT_KEY_MISSING 问题数（应为多条独立问题）
r = await api('/amazon/api/v1/dq/issues?issueStatus=OPEN&limit=500');
const issuesAfter = data(r) || [];
result.issuesAfterByRule = cntByRule(issuesAfter);
const pkm = issuesAfter.filter(x => x.ruleCode === 'PRODUCT_KEY_MISSING');
result.pkmCount = pkm.length;
result.pkmSample = pkm.slice(0,3).map(x => ({ issueKey:x.issueKey, objectId:x.objectId, title:x.issueTitle, currentValue:x.currentValue }));
rec('PRODUCT_KEY_MISSING 生成多条独立问题', pkm.length > 1, 'count='+pkm.length+' sample='+JSON.stringify(result.pkmSample));
rec('独立问题 object_id 为真实商品主键', pkm.length>0 && pkm.every(x=>/^\d+$/.test(String(x.objectId||''))), 'sample objectId='+(pkm[0]&&pkm[0].objectId));

// 7) 补录能力
if (pkm.length) {
  r = await api('/amazon/api/v1/dq/repair-capability?ruleCode=PRODUCT_KEY_MISSING');
  const cap = data(r) || {};
  result.capability = cap;
  rec('补录能力可用(FIELD/sku,asIN,marketplaceid)', cap.supported === true && cap.mode === 'FIELD', JSON.stringify(cap));
}

fs.writeFileSync(OUT, JSON.stringify(result, null, 2));
console.log('WROTE', OUT);
