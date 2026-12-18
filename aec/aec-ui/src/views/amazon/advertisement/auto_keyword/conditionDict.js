/**
 * 自动加词「条件组」字典与 DSL 工具（P1）。
 * 候选项于 2026-12-14 从赛狐后台 step=2 逐下拉实际抓取核实，非推断。
 * 缺失数据不臆造：未在竞品确认的项（如排除近枚举）沿用时间窗枚举并标注。
 */

// 对象维度
export const OBJECT_TYPES = [
  { value: 'CAMPAIGN', label: '广告活动' },
  { value: 'ADGROUP', label: '广告组' },
  { value: 'TARGETING', label: '投放' },
  { value: 'SEARCH_TERM', label: '搜索词' },
  { value: 'AD_SLOT', label: '广告位' },
  { value: 'AD_PRODUCT', label: '广告产品' }
];

// 时间基准
export const TIME_BASIS = [
  { value: 'CYCLE', label: '按周期时间' },
  { value: 'CUMULATIVE', label: '累计时间' }
];

// 时间窗口（当天/昨天/过去2..11天）
export const WINDOWS = [
  { value: 'TODAY', label: '当天' },
  { value: 'YESTERDAY', label: '昨天' },
  ...Array.from({ length: 10 }, (_, i) => ({ value: 'LAST_' + (i + 2) + '_DAYS', label: '过去' + (i + 2) + '天' }))
];

// 指标（12 个，真实抓取）
export const METRICS = [
  { value: 'IMPRESSIONS', label: '广告曝光量' },
  { value: 'CLICKS', label: '广告点击量' },
  { value: 'COST', label: '广告花费' },
  { value: 'ORDERS', label: '广告订单量' },
  { value: 'UNITS', label: '广告销量' },
  { value: 'SALES', label: '广告销售额' },
  { value: 'CVR', label: '广告转化率' },
  { value: 'CTR', label: '广告点击率' },
  { value: 'ACOS', label: 'ACoS' },
  { value: 'ROAS', label: 'ROAS' },
  { value: 'CPC', label: 'CPC' },
  { value: 'CPA', label: 'CPA' }
];

// 聚合方式
export const AGGS = [
  { value: 'SUM', label: '总和' },
  { value: 'AVG', label: '平均值' }
];

// 比较符（含"介于"区间）
export const OPS = [
  { value: 'GTE', label: '>=', symbol: '>=' },
  { value: 'LTE', label: '<=', symbol: '<=' },
  { value: 'GT', label: '>', symbol: '>' },
  { value: 'LT', label: '<', symbol: '<' },
  { value: 'EQ', label: '=', symbol: '=' },
  { value: 'BETWEEN', label: '介于', symbol: '介于' }
];

// 阈值类型
export const VALUE_TYPES = [
  { value: 'FIXED', label: '固定值' },
  { value: 'DYNAMIC', label: '动态指标' }
];

// 执行设置
export const FREQ = [{ value: 'MULTIPLE', label: '执行多次' }];
export const TIME_UNITS = [{ value: 'DAY', label: '天' }, { value: 'HOUR', label: '小时' }];
export const EXEC_MODES = [{ value: 'AUTO', label: '系统自动' }, { value: 'MANUAL', label: '人工确认后' }];
export const FAIL_ACTIONS = [{ value: 'OFF', label: '关闭' }, { value: 'ON_FAILURE', label: '在执行失败时' }];

// ---------- 标签查找 ----------
function labelOf(dict, value) {
  const hit = dict.find(x => x.value === value);
  return hit ? hit.label : (value == null || value === '' ? '' : String(value));
}
export function objectTypeLabel(v) { return labelOf(OBJECT_TYPES, v); }
export function timeBasisLabel(v) { return labelOf(TIME_BASIS, v); }
export function windowLabel(v) { return labelOf(WINDOWS, v); }
export function metricLabel(v) { return labelOf(METRICS, v); }
export function aggLabel(v) { return labelOf(AGGS, v); }
export function opSymbol(v) { return labelOf(OPS, v); }
export function valueTypeLabel(v) { return labelOf(VALUE_TYPES, v); }

// ---------- 百分比指标 ----------
// 这四类指标在 DSL 内部以「小数」存储（ACOS 0.3 = 30%，CTR/CVR 同理，ROAS 3 = 300%），
// 与后端 ConditionEvaluator.metricValue 的 cost/sales、clicks/impressions 等计算口径一致。
// 界面统一按「百分比数值」展示并带 % 标志，输入时再 ÷100 存回小数，避免用户分不清 0.3 还是 30。
export const PERCENT_METRICS = ['ACOS', 'ROAS', 'CTR', 'CVR'];
export function isPercentMetric(v) { return PERCENT_METRICS.indexOf(v) >= 0; }

/** DSL 数值 → 展示值：百分比指标 ×100 并附加 %；其它指标原样返回数值 */
export function formatMetricValue(metric, v) {
  if (v == null || v === '') return '';
  const n = Number(v);
  if (!isFinite(n)) return String(v);
  if (!isPercentMetric(metric)) return n;
  const p = Math.round(n * 100 * 10000) / 10000; // 规避浮点尾数
  return p + '%';
}

/** 展示值 → DSL 数值：百分比指标去掉 % 后 ÷100；其它指标原样返回数值 */
export function parseMetricValue(metric, v) {
  if (v == null || v === '') return null;
  const s = String(v).replace('%', '').trim();
  if (s === '') return null;
  const n = Number(s);
  if (!isFinite(n)) return null;
  if (!isPercentMetric(metric)) return n;
  return Math.round((n / 100) * 10000) / 10000; // 规避浮点尾数
}

// ---------- DSL 默认值 ----------
export function defaultCondition() {
  return {
    timeBasis: 'CYCLE',
    window: 'LAST_7_DAYS',
    excludeEnabled: false,
    excludeRecentDays: 0,
    metric: 'CLICKS',
    agg: 'SUM',
    op: 'GTE',
    valueType: 'FIXED',
    value: 0,
    value2: null,       // BETWEEN 区间上限
    dynamicMetric: null // 动态指标参照
  };
}
export function defaultGroup() {
  return { id: 'g' + Date.now() + Math.floor(Math.random() * 1000), logic: 'AND', conditions: [defaultCondition()] };
}
/** DSL 默认结构：组间 OR（满足任一条件组），组内 AND */
export function defaultDSL() {
  return { groupLogic: 'OR', groups: [defaultGroup()] };
}
/**
 * 规则模板（P3）：只预设"触发条件组"，动作本期固定为加词（不臆造未实现的调价/否词动作）。
 * 点击模板即用预设条件填充编辑器，用户可再修改。
 */
export const RULE_TEMPLATES = [
  {
    key: 'HIGH_CONV',
    name: '高转化搜索词转精准',
    desc: '近7天点击≥5 且 转化≥1 且 ACoS≤30%，命中即转精准加词',
    build: () => ({
      groupLogic: 'OR',
      groups: [{ id: 'g' + Date.now(), logic: 'AND', conditions: [
        { ...defaultCondition(), metric: 'CLICKS', op: 'GTE', value: 5 },
        { ...defaultCondition(), metric: 'ORDERS', op: 'GTE', value: 1 },
        { ...defaultCondition(), metric: 'ACOS', op: 'LTE', value: 0.3 }
      ] }]
    })
  },
  {
    key: 'LOW_ACOS_SCALE',
    name: '低ACOS扩量',
    desc: '近7天 ACoS≤20% 且 订单≥2，扩量加精准词',
    build: () => ({
      groupLogic: 'OR',
      groups: [{ id: 'g' + Date.now(), logic: 'AND', conditions: [
        { ...defaultCondition(), metric: 'ACOS', op: 'LTE', value: 0.2 },
        { ...defaultCondition(), metric: 'ORDERS', op: 'GTE', value: 2 }
      ] }]
    })
  },
  {
    key: 'HIGH_CLICK_WATCH',
    name: '高点击观察（人工确认后）',
    desc: '近7天点击≥20 且 ACoS≥50%，命中后人工确认再加词，避免浪费预算',
    build: () => ({
      groupLogic: 'OR',
      groups: [{ id: 'g' + Date.now(), logic: 'AND', conditions: [
        { ...defaultCondition(), metric: 'CLICKS', op: 'GTE', value: 20 },
        { ...defaultCondition(), metric: 'ACOS', op: 'GTE', value: 0.5 }
      ] }]
    })
  }
];

/** 是否为空 DSL（没有有效条件组） */
export function isEmptyDSL(dsl) {
  return !dsl || !Array.isArray(dsl.groups) || dsl.groups.length === 0 ||
    dsl.groups.every(g => !g.conditions || g.conditions.length === 0);
}

/**
 * 条件组 → 自然语言摘要（对齐赛狐："当满足以下【任一】条件组时，执行多次"）
 * 返回 { headline, groups: [{title, lines:[...]}] }
 */
export function summarizeDSL(dsl) {
  if (isEmptyDSL(dsl)) return { headline: '未配置条件', groups: [] };
  const gl = dsl.groupLogic === 'AND' ? '所有' : '任一';
  const out = { headline: '当满足以下【' + gl + '】条件组时，执行多次', groups: [] };
  (dsl.groups || []).forEach((g, gi) => {
    const lines = [];
    (g.conditions || []).forEach((c, ci) => {
      const joiner = ci === 0 ? '' : (g.logic === 'OR' ? '或 ' : '且 ');
      const w = windowLabel(c.window);
      const m = metricLabel(c.metric);
      const a = aggLabel(c.agg);
      const op = opSymbol(c.op);
      let val;
      if (c.valueType === 'DYNAMIC') {
        val = metricLabel(c.dynamicMetric) || '动态指标';
      } else if (c.op === 'BETWEEN') {
        val = formatMetricValue(c.metric, c.value) + '~' + formatMetricValue(c.metric, c.value2);
      } else {
        const f = formatMetricValue(c.metric, c.value);
        val = f === '' ? '' : String(f);
      }
      let text = joiner + w + '【' + m + a + op + val + '】';
      if (c.excludeRecentDays && c.excludeRecentDays > 0) text += '（排除近' + c.excludeRecentDays + '天）';
      lines.push(text);
    });
    out.groups.push({ title: '条件组' + (gi + 1), logic: g.logic, lines });
  });
  return out;
}

// ---------- 加词匹配方式 ----------
export const MATCH_TYPES = [
  { value: 'EXACT', label: '精准匹配', desc: '买家搜索词与关键词完全一致（或极其接近的变体）时展示' },
  { value: 'PHRASE', label: '词组匹配', desc: '买家搜索词包含该词组或词序相近时展示' },
  { value: 'BROAD', label: '广泛匹配', desc: '买家搜索词与该词相关（含近义词、拼写变体等）时展示' }
];
export function matchTypeLabel(v) {
  return labelOf(MATCH_TYPES, v || 'EXACT');
}

// ---------- 定时计划（大白话）----------
export const SCHEDULE_TYPES = [
  { value: 'DAYS_TIMES', label: '每隔多少天执行多少次' },
  { value: 'INTERVAL_HOURS', label: '每隔多少小时执行一次' }
];
export const BID_MODES = [
  { value: 'FIXED', label: '页面固定竞价' },
  { value: 'ADGROUP_DEFAULT', label: '使用广告组默认竞价' }
];

/** 由开始时间 + 每天次数推算出当天的各个执行时刻（间隔按 24/m 小时平均分配） */
export function schedulePoints(startTime, timesPerDay) {
  const parts = String(startTime || '06:00').split(':');
  const h = Number(parts[0]) || 0;
  const m = Number(parts[1]) || 0;
  const n = Math.max(1, Math.min(4, Number(timesPerDay) || 1));
  const stepMin = 1440 / n;
  const pts = [];
  for (let i = 0; i < n; i++) {
    let total = Math.round(h * 60 + m + i * stepMin);
    total = ((total % 1440) + 1440) % 1440;
    pts.push(String(Math.floor(total / 60)).padStart(2, '0') + ':' + String(total % 60).padStart(2, '0'));
  }
  return pts.sort();
}

/** 把大白话定时的表单值转成 Quartz 6 段 cron（秒 分 时 日 月 周） */
export function buildScheduleCron(s) {
  if (s.scheduleType === 'INTERVAL_HOURS') {
    const n = Math.max(1, Math.min(23, Number(s.intervalHours) || 6));
    return n === 1 ? '0 0 * * * ?' : ('0 0 */' + n + ' * * ?');
  }
  const d = Math.max(1, Math.min(30, Number(s.everyDays) || 1));
  const m = Math.max(1, Math.min(4, Number(s.timesPerDay) || 1));
  const start = s.startTime || '06:00';
  const mm = String(Number(String(start).split(':')[1] || 0));
  const hours = Array.from(new Set(schedulePoints(start, m).map(p => String(Number(p.split(':')[0])))))
    .sort((a, b) => Number(a) - Number(b)).join(',');
  return '0 ' + mm + ' ' + hours + ' ' + (d === 1 ? '*' : ('1/' + d)) + ' * ?';
}

/** 规则配置 → 大白话计划说明 */
export function describeSchedule(s) {
  if (!s) return '';
  if (s.scheduleType === 'INTERVAL_HOURS') {
    const n = Number(s.intervalHours) || 6;
    return '每 ' + n + ' 小时执行一次';
  }
  if (s.scheduleType === 'DAYS_TIMES') {
    const d = Number(s.everyDays) || 1;
    const m = Number(s.timesPerDay) || 1;
    return '每 ' + d + ' 天执行 ' + m + ' 次（每天 ' + schedulePoints(s.startTime, m).join('、') + '）';
  }
  return '';
}

/** 旧规则只有 cron 字段时的大白话回退说明（常见形态） */
export function describeCron(cron) {
  const c = String(cron || '').trim();
  if (!c) return '';
  let m = c.match(/^0\s+0\s+\*\/(\d+)\s+\*\s+\*\s+\?$/);
  if (m) return '每 ' + m[1] + ' 小时执行一次';
  m = c.match(/^0\s+(\d+)\s+([\d,]+)\s+1\/(\d+)\s+\*\s+\?$/);
  if (m) {
    const times = m[2].split(',').map(h => String(h).padStart(2, '0') + ':' + String(m[1]).padStart(2, '0'));
    return '每 ' + m[3] + ' 天执行 ' + times.length + ' 次（每天 ' + times.join('、') + '）';
  }
  m = c.match(/^0\s+(\d+)\s+([\d,]+)\s+\*\s+\*\s+\?$/);
  if (m) {
    const times = m[2].split(',').map(h => String(h).padStart(2, '0') + ':' + String(m[1]).padStart(2, '0'));
    return '每天执行 ' + times.length + ' 次（每天 ' + times.join('、') + '）';
  }
  m = c.match(/^0\s+0\s+(\d+)\s+\*\s+\*\s+\?$/);
  if (m) return '每天 ' + String(m[1]).padStart(2, '0') + ':00 执行 1 次';
  return '每天按计划执行（' + c + '）';
}

/** 旧规则编辑回显：从 cron 反推可编辑的大白话字段，无法识别时回退每天 06:00 一次 */
export function scheduleFromCron(cron) {
  const c = String(cron || '').trim();
  let m = c.match(/^0\s+0\s+\*\/(\d+)\s+\*\s+\*\s+\?$/);
  if (m) return { scheduleType: 'INTERVAL_HOURS', intervalHours: Number(m[1]), everyDays: 1, timesPerDay: 1, startTime: '06:00' };
  m = c.match(/^0\s+(\d+)\s+([\d,]+)\s+1\/(\d+)\s+\*\s+\?$/);
  if (m) {
    const hs = m[2].split(',').map(Number).sort((a, b) => a - b);
    return { scheduleType: 'DAYS_TIMES', intervalHours: 6, everyDays: Number(m[3]), timesPerDay: hs.length,
      startTime: String(hs[0]).padStart(2, '0') + ':' + String(m[1]).padStart(2, '0') };
  }
  m = c.match(/^0\s+(\d+)\s+([\d,]+)\s+\*\s+\*\s+\?$/);
  if (m) {
    const hs = m[2].split(',').map(Number).sort((a, b) => a - b);
    return { scheduleType: 'DAYS_TIMES', intervalHours: 6, everyDays: 1, timesPerDay: hs.length,
      startTime: String(hs[0]).padStart(2, '0') + ':' + String(m[1]).padStart(2, '0') };
  }
  m = c.match(/^0\s+0\s+(\d+)\s+\*\s+\*\s+\?$/);
  if (m) return { scheduleType: 'DAYS_TIMES', intervalHours: 6, everyDays: 1, timesPerDay: 1,
    startTime: String(m[1]).padStart(2, '0') + ':00' };
  return { scheduleType: 'DAYS_TIMES', intervalHours: 6, everyDays: 1, timesPerDay: 1, startTime: '06:00' };
}
