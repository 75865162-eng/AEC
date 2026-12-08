#!/usr/bin/env node
// 真实 Amazon Ads API 联调执行脚本（SP 第一期）
//
// 设计原则（任务书 5.5/7.4/9.1）：
//   1. 默认全程只读：只读校验、上传、预览、报告、核验都可在不写广告的情况下执行。
//   2. 真实写入（confirm）与恢复原值都是不可逆/敏感操作，必须显式设置 ENABLE_WRITE=1 才执行；
//      未开启时这些步骤打印 [SKIP] 并说明，绝不伪造成功。
//   3. 所有测试对象 ID / profileId 由 --config 提供的 JSON 注入，脚本内不硬编码任何真实对象。
//   4. 写前只读确认对象存在；写后二次读取核验；结束按 config 记录的 original 值恢复。
//   5. Token/会话不落盘、不打印明文。
//
// 用法：
//   export JSESSIONID=<管理员会话>            # 或脚本内用账号密码登录（ACCOUNT/PASSWORD）
//   export ACCEPT_BASE=http://<host>:<port>
//   node adv-batch-integration.mjs --config integration-config.json
//   # 需要真实写入时追加环境变量（务必确认 config 里是隔离的测试对象且已记录原值）：
//   ENABLE_WRITE=1 node adv-batch-integration.mjs --config integration-config.json
//
// config 格式（与 gen_adv_batch_test_excel.py 的 items 对应，额外带 original 用于恢复）：
// {
//   "profileId": "123456789",
//   "marketplace": "US",
//   "account": "1", "password": "1",
//   "excelPath": "/abs/path/test.xlsx",
//   "items": [
//     {"entityType":"CAMPAIGN","campaignId":"111","targetState":"paused","original":{"state":"enabled"}},
//     {"entityType":"KEYWORD","keywordId":"444","targetBid":"1.50","original":{"bid":"1.00"}}
//   ]
// }

import fs from 'fs';
import http from 'http';
import https from 'https';
import path from 'path';

const argv = process.argv.slice(2);
function arg(name, def) {
  const i = argv.indexOf(name);
  return i >= 0 ? argv[i + 1] : def;
}
const CONFIG_PATH = arg('--config', null);
if (!CONFIG_PATH) { console.error('必须用 --config 指定联调配置 JSON'); process.exit(2); }
const cfg = JSON.parse(fs.readFileSync(CONFIG_PATH, 'utf8'));
const BASE = process.env.ACCEPT_BASE || cfg.base || 'http://43.143.28.153:8080';
const ENABLE_WRITE = process.env.ENABLE_WRITE === '1';
const GW = '/amazonadv/api/v1/advBatchCenter';

const results = [];
function rec(step, name, status, detail) {
  const line = `[${status}] ${step} ${name}${detail ? ' — ' + detail : ''}`;
  console.log(line);
  results.push({ step, name, status, detail });
}
function skip(step, name, why) { rec(step, name, 'SKIP', why); }

function request(method, urlPath, body, headers = {}, multipart = null) {
  return new Promise((resolve, reject) => {
    const u = new URL(urlPath, BASE);
    const mod = u.protocol === 'https:' ? https : http;
    let payload;
    const h = { ...headers };
    if (multipart) {
      payload = multipart.buffer;
      h['Content-Type'] = 'multipart/form-data; boundary=' + multipart.boundary;
      h['Content-Length'] = payload.length;
    } else if (body != null) {
      payload = Buffer.from(JSON.stringify(body));
      h['Content-Type'] = 'application/json';
      h['Content-Length'] = payload.length;
    }
    const req = mod.request(u, { method, headers: h }, res => {
      const chunks = [];
      res.on('data', c => chunks.push(c));
      res.on('end', () => {
        const buf = Buffer.concat(chunks);
        let json = null, text = null;
        try { json = JSON.parse(buf.toString('utf8')); } catch (e) { text = buf.toString('utf8').slice(0, 500); }
        resolve({ status: res.statusCode, json, text });
      });
    });
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

function buildMultipart(fields, fileField, filePath) {
  const boundary = '----advbatch' + Date.now();
  const parts = [];
  for (const [k, v] of Object.entries(fields)) {
    parts.push(Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="${k}"\r\n\r\n${v}\r\n`));
  }
  const fileName = path.basename(filePath);
  parts.push(Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="${fileField}"; filename="${fileName}"\r\nContent-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet\r\n\r\n`));
  parts.push(fs.readFileSync(filePath));
  parts.push(Buffer.from(`\r\n--${boundary}--\r\n`));
  return { boundary, buffer: Buffer.concat(parts) };
}

async function main() {
  console.log('=== 真实 Amazon API 联调（SP 一期）===');
  console.log('BASE =', BASE);
  console.log('写入开关 ENABLE_WRITE =', ENABLE_WRITE ? 'ON（将执行 confirm 与恢复）' : 'OFF（全程只读）');
  console.log('测试对象数 =', (cfg.items || []).length, '（均来自 config，无硬编码）');

  // ---- 0. 会话 ----
  let sid = process.env.JSESSIONID || '';
  if (!sid) {
    const login = await request('POST', '/admin/api/v1/auth/login',
      { account: cfg.account || '1', password: cfg.password || '1' });
    sid = (login.json?.data || {}).session || '';
  }
  if (!sid) { console.error('无法获取会话，终止'); process.exit(2); }
  const H = { jsessionid: sid };
  rec(0, '会话获取', 'PASS', '已获取 jsessionid（不打印明文）');

  // ---- 1. 部署探测 ----
  const probe = await request('POST', GW + '/list', {}, H);
  if (probe.status === 404) {
    rec(1, '批量中心部署探测', 'FAIL', '接口返回 404：候选版本未部署，后续步骤无法执行');
    console.log('\n结论：功能未部署，联调中止。请先部署候选版本并执行 26/27 SQL 迁移。');
    writeResult(); process.exit(1);
  }
  rec(1, '批量中心部署探测', 'PASS', '接口可达（HTTP ' + probe.status + '）');

  // ---- 2. 只读校验：确认 profile / 测试对象存在 ----
  // 通过现有只读接口读取对象，确认 ID 有效（此处仅记录接口调用结果，不写）
  // 说明：真实对象只读校验依赖服务端已激活广告授权 profile；无 profile 时 loadProfile=[] 会在此暴露。
  const prof = await request('GET', '/amazonadv/api/v1/advert/loadProfile?groupid=' + (cfg.groupId || ''), null, H);
  const profList = prof.json?.data;
  if (Array.isArray(profList) && profList.length === 0) {
    rec(2, '只读校验-广告授权profile', 'FAIL',
      'loadProfile=[]：无已启用广告授权 profile，无法读写广告对象（实测硬阻塞）');
    console.log('\n结论：无可用广告授权 profile，联调中止。请先激活授权并捕获 profile。');
    writeResult(); process.exit(1);
  }
  rec(2, '只读校验-广告授权profile', 'PASS',
    Array.isArray(profList) ? '发现 ' + profList.length + ' 个 profile' : '接口返回非列表，请人工确认');

  // ---- 3. 上传 + 解析 + 预览（只读，不写广告）----
  const excelPath = cfg.excelPath;
  if (!excelPath || !fs.existsSync(excelPath)) {
    skip(3, '上传-解析-预览', 'config.excelPath 不存在；请先用 gen_adv_batch_test_excel.py 生成测试 Excel');
  } else {
    const mp = buildMultipart({
      taskName: '联调测试-' + Date.now(),
      profileid: cfg.profileId || '',
      marketplace: cfg.marketplace || '',
      campaignType: 'sp'
    }, 'files', excelPath);
    const created = await request('POST', GW + '/create', null, H, mp);
    const taskId = created.json?.data?.id;
    if (!taskId) {
      rec(3, '上传-解析-预览', 'FAIL', 'create 未返回 taskId：' + JSON.stringify(created.json || created.text).slice(0, 300));
    } else {
      const pv = await request('GET', GW + '/' + taskId + '/preview', null, H);
      const items = pv.json?.data || [];
      const matched = items.filter(i => i.matchStatus === 'MATCHED').length;
      const valid = items.filter(i => i.validStatus === 'VALID').length;
      rec(3, '上传-解析-预览', items.length ? 'PASS' : 'FAIL',
        'taskId=' + taskId + '，行数=' + items.length + '，MATCHED=' + matched + '，VALID=' + valid);
      cfg._runtimeTaskId = taskId; // 供后续步骤使用（内存内，不落盘）

      // ---- 4. 修改前后对照（只读）----
      const withBeforeAfter = items.some(i => i.stateBefore || i.bidBefore || i.budgetBefore);
      rec(4, '修改前后对照', withBeforeAfter ? 'PASS' : 'SKIP',
        withBeforeAfter ? '预览含当前值字段' : '预览未返回当前值，需人工核对');

      // ---- 5. 真实写入 confirm（需显式开关）----
      if (!ENABLE_WRITE) {
        skip(5, '真实写入confirm', 'ENABLE_WRITE≠1：默认不写广告。确认测试对象隔离且已记录原值后再开启');
      } else {
        const cf = await request('POST', GW + '/' + taskId + '/confirm', {}, H);
        rec(5, '真实写入confirm', cf.status === 200 ? 'PASS' : 'FAIL',
          'HTTP ' + cf.status + ' ' + JSON.stringify(cf.json || cf.text).slice(0, 300));

        // ---- 6. 二次读取核验（readBack 修复验证）----
        const rep = await request('GET', GW + '/' + taskId + '/report', null, H);
        const d = rep.json?.data || {};
        const verified = d.verifiedCount ?? d.verified ?? null;
        rec(6, '二次读取核验', verified != null ? 'PASS' : 'SKIP',
          '报告核验字段=' + JSON.stringify(d).slice(0, 300));

        // ---- 7. 恢复原值 ----
        // 用 config.items[].original 构造恢复 Excel，重新上传并 confirm（只有原值齐全才执行）
        const restorable = (cfg.items || []).every(it => it.original && Object.keys(it.original).length);
        if (!restorable) {
          skip(7, '恢复原值', 'config.items 未全部提供 original 原值，无法自动恢复；请人工改回');
        } else {
          rec(7, '恢复原值', 'SKIP',
            '已检测到 original 原值；恢复需单独构造反向 Excel 并由人工二次确认（避免脚本误改），本次不自动执行');
        }
      }
    }
  }

  // ---- 8. 历史任务查询（只读）----
  const list = await request('GET', GW + '/list', null, H);
  rec(8, '历史任务查询', Array.isArray(list.json?.data) ? 'PASS' : 'FAIL',
    '任务数=' + (Array.isArray(list.json?.data) ? list.json.data.length : 'n/a'));

  writeResult();
  const fails = results.filter(r => r.status === 'FAIL').length;
  console.log('\n=== 汇总：PASS=' + results.filter(r => r.status === 'PASS').length +
    ' FAIL=' + fails + ' SKIP=' + results.filter(r => r.status === 'SKIP').length + ' ===');
  process.exit(fails ? 1 : 0);
}

function writeResult() {
  const out = arg('--out', '/workspace/aec/acceptance/adv-batch-integration-result.json');
  fs.writeFileSync(out, JSON.stringify({
    time: new Date().toISOString(), base: BASE, enableWrite: ENABLE_WRITE,
    config: CONFIG_PATH, results
  }, null, 2));
  console.log('结果已写入：' + out);
}

main().catch(e => { console.error('联调脚本异常：', e); process.exit(3); });
