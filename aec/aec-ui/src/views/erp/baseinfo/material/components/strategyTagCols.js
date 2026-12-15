// 经营标签列表展示工具：一次性分维度拉取经营标签，按 ASIN(回退 sku) 建索引，
// 供本地产品列表按行展示 A/B/C/D/F 五维经营打标结果。
// 设计要点：
//  - 商品策略中心标签表按 子SKU(sku) + 站点 存储，本地产品主档 SKU 即 ASIN，通过 asin 字段桥接；
//  - 一次并行拉 5 个维度（单维度数据量小，避免一次性拉全量 tags 2.7MB 解析失败）；
//  - 模块级缓存：索引只加载一次，翻页/搜索复用；打标后调用 refreshStrategyTagIndex() 失效重建。
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';

const DIMS = ['A', 'B', 'C', 'D', 'F'];

// tagCode -> 中文，与 ProductTagPanel 的 options 保持一致（单一事实源在后端 tagCode，这里仅做展示映射）
const LABELS = {
	A_NEW: '新品期', A_GROWTH: '成长期', A_MATURE: '成熟期', A_DECLINE: '衰退期',
	B_OUT_OF_STOCK: '马上断货', B_LOW: '库存不足', B_HEALTHY: '库存合适', B_OVERSTOCK: '库存冗余',
	C_NEW_PROTECT: '新品保护', C_NEW_ACCELERATE: '新品加速', C_NEW_TEST: '新品测试',
	C_DECLINE_REVIEW: '衰退复盘', C_CONTROL: '控量', C_DEFEND: '防守', C_CLEAR: '清仓', C_BALANCE: '平衡',
	D_PEAK: '旺季', D_NORMAL: '平季', D_LOW: '淡季',
	F_GROWTH: '增长', F_PROFIT: '利润', F_CLEARANCE: '清库存', F_HOLD: '维持',
	NEEDS_DATA: '待补数据'
};

let cache = null;       // Promise<index>，索引: key(asin或sku) -> { A:'中文', B:'中文', ... , '__codes':{A:tagCode,...} }
let cacheTs = 0;

function labelOf(code) {
	if (!code) return '';
	return LABELS[code] || code;
}

// 构建索引：一次并行拉 5 维，按 asin 优先、sku 回退建键。
// 注意 request 拦截器按 config.url 去重会 cancel 同 URL 的并行请求，故每维带 ignoreRepeat 放行
// （后端忽略该未知参数，无害；与 productImages 的写法一致）。
async function buildIndex() {
	const results = await Promise.allSettled(DIMS.map(d => p1StrategyApi.queryTags({ dimension: d, limit: 8000, ignoreRepeat: true })));
	const index = {};
	results.forEach((r, i) => {
		if (r.status !== 'fulfilled') return;
		const dim = DIMS[i];
		const rows = (r.value && r.value.data) || [];
		rows.forEach(t => {
			if (!t) return;
			// 以 asin 为主键（本地产品 SKU 即 ASIN）；无 asin 时回退 sku
			const key = t.asin || t.sku;
			if (!key) return;
			if (!index[key]) index[key] = { __codes: {} };
			// 同一 asin 多站点可能重复：人工(MANUAL)优先，其次首个有值
			const prev = index[key].__codes[dim];
			if (!prev || t.source === 'MANUAL') {
				index[key].__codes[dim] = t.tagCode || null;
				index[key]['src_' + dim] = t.source;
			}
		});
	});
	// 生成中文展示字段
	Object.keys(index).forEach(k => {
		const codes = index[k].__codes;
		DIMS.forEach(d => { index[k][d] = labelOf(codes[d]); });
	});
	return index;
}

// 获取索引（带缓存）
export function getStrategyTagIndex(force = false) {
	if (force || !cache) {
		cache = buildIndex().catch(e => {
			cache = null; // 失败不缓存，下次重试
			throw e;
		});
		cacheTs = Date.now();
	}
	return cache;
}

// 打标后刷新索引
export function refreshStrategyTagIndex() {
	return getStrategyTagIndex(true);
}

// 取某个本地产品 SKU(即ASIN) 的五维标签结构化数组：
// [{dim:'A',label:'生命周期',text:'成熟期',code:'A_MATURE',source:'MANUAL'}, ...]（仅返回有标签的维度）
export function tagListOf(sku, index) {
	if (!sku || !index) return [];
	const row = index[sku] || index[String(sku).toUpperCase()] || null;
	if (!row) return [];
	const dimNames = { A: '生命周期', B: '库存健康', C: '经营策略', D: '季节', F: '经营目标' };
	const out = [];
	DIMS.forEach(d => {
		const code = row.__codes[d];
		if (code) out.push({ dim: d, label: dimNames[d], text: row[d] || labelOf(code), code, source: row['src_' + d] || '' });
	});
	return out;
}

// 取汇总展示文本（如 "成熟期 · 库存合适 · 清仓"），未打标返回空串
export function tagTextOf(sku, index) {
	return tagListOf(sku, index).map(t => t.text).join(' · ');
}

export default { getStrategyTagIndex, refreshStrategyTagIndex, tagListOf, tagTextOf };
