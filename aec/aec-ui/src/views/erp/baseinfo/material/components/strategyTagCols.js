// 经营标签列表展示工具：一次性分维度拉取经营标签，按 ASIN(回退 sku) 建索引，
// 供本地产品列表按行展示 A/B/C/F 四维经营打标结果（季节 D 维已下线，季节性由淡旺季月份权重表表达）。
// 设计要点：
//  - 商品策略中心标签表按 子SKU(sku) + 站点 存储，本地产品主档 SKU 即 ASIN，通过 asin 字段桥接；
//  - 一次并行拉 4 个维度（单维度数据量小，避免一次性拉全量 tags 2.7MB 解析失败）；
//  - 模块级缓存：索引只加载一次，翻页/搜索复用；打标后调用 refreshStrategyTagIndex() 失效重建。
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';

const DIMS = ['A', 'B', 'C', 'F'];

// tagCode -> 中文，与 ProductTagPanel 的 options 保持一致（单一事实源在后端 tagCode，这里仅做展示映射）
const LABELS = {
	A_NEW: '新品期', A_GROWTH: '成长期', A_MATURE: '成熟期', A_DECLINE: '衰退期',
	B_OUT_OF_STOCK: '马上断货', B_LOW: '库存不足', B_HEALTHY: '库存合适', B_OVERSTOCK: '库存冗余',
	C_NEW_PROTECT: '新品保护', C_NEW_ACCELERATE: '新品加速', C_NEW_TEST: '新品测试',
	C_DECLINE_REVIEW: '衰退复盘', C_CONTROL: '控量', C_DEFEND: '防守', C_CLEAR: '清仓', C_BALANCE: '平衡',
	F_GROWTH: '增长', F_PROFIT: '利润', F_CLEARANCE: '清库存', F_HOLD: '维持',
	NEEDS_DATA: '待补数据'
};

let cache = null;       // Promise<index>，索引: key(asin或sku) -> { A:'中文', B:'中文', ... , '__codes':{A:tagCode,...} }
let cacheTs = 0;

function labelOf(code) {
	if (!code) return '';
	return LABELS[code] || code;
}

// 标签颜色：库存健康分档用不同颜色区分（断货红/不足橙/合适绿/冗余蓝/待补灰），其余维度沿用灰/人工黄
const TAG_TYPES = {
	B_OUT_OF_STOCK: 'danger',
	B_LOW: 'warning',
	B_HEALTHY: 'success',
	B_OVERSTOCK: 'primary',
	NEEDS_DATA: 'info'
};

// 同维度标签排序权重（列头点击排序时按业务口径：断货 > 不足 > 合适 > 冗余 > 待补）
const TAG_RANKS = {
	A: { A_NEW: 1, A_GROWTH: 2, A_MATURE: 3, A_DECLINE: 4 },
	B: { B_OUT_OF_STOCK: 1, B_LOW: 2, B_HEALTHY: 3, B_OVERSTOCK: 4 },
	C: { C_NEW_PROTECT: 1, C_NEW_ACCELERATE: 2, C_NEW_TEST: 3, C_DECLINE_REVIEW: 4, C_CONTROL: 5, C_DEFEND: 6, C_CLEAR: 7, C_BALANCE: 8 },
	F: { F_GROWTH: 1, F_PROFIT: 2, F_CLEARANCE: 3, F_HOLD: 4 }
};

export function tagTypeOf(tag) {
	if (!tag || !tag.code) return 'info';
	const t = TAG_TYPES[tag.code];
	if (t) return t;
	return tag.source === 'MANUAL' ? 'warning' : 'info';
}

// 库存冗余用蓝色区分（主题 primary 与 warning 同为橙色，易混淆）
export function tagStyleOf(tag) {
	if (tag && tag.code === 'B_OVERSTOCK') {
		return { color: '#3370ff', backgroundColor: '#eef4ff', borderColor: '#b8d0ff' };
	}
	return null;
}

export function tagSortRank(dim, code) {
	if (!code || code === 'NEEDS_DATA') return 999;
	const m = TAG_RANKS[dim];
	return (m && m[code]) || 900;
}

// 同一 ASIN 跨站点合并时的标签选择（本地产品主档不区分站点，只能展示一个标签）：
// 1) 人工(MANUAL)优先，保护人工决策；
// 2) 非 NEEDS_DATA 的真实分档优先于待补数据（避免 BR 等无销量站点的 NEEDS_DATA 覆盖 US 有效分档）；
// 3) 同为真实分档时美国主站(ATVPDKIKX0DER)优先，其余保持先到先得。
function shouldPickTag(cur, next) {
	if (!cur) return true;
	const curManual = cur.source === 'MANUAL';
	const nextManual = next.source === 'MANUAL';
	if (curManual !== nextManual) return nextManual;
	if (nextManual) return true;
	const curNeed = !cur.tagCode || cur.tagCode === 'NEEDS_DATA';
	const nextNeed = !next.tagCode || next.tagCode === 'NEEDS_DATA';
	if (curNeed !== nextNeed) return !nextNeed;
	const curUs = cur.marketplaceid === 'ATVPDKIKX0DER';
	const nextUs = next.marketplaceid === 'ATVPDKIKX0DER';
	if (curUs !== nextUs) return nextUs;
	return false;
}

// 构建索引：一次并行拉 4 维，按 asin 优先、sku 回退建键。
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
			if (!index[key]) index[key] = { __codes: {}, __picked: {} };
			// 同一 asin 多站点可能重复：人工(MANUAL)优先，其次真实分档优先、美国主站优先
			if (shouldPickTag(index[key].__picked[dim], t)) {
				index[key].__picked[dim] = t;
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

// 取某个本地产品 SKU(即ASIN) 的四维标签结构化数组：
// [{dim:'A',label:'生命周期',text:'成熟期',code:'A_MATURE',source:'MANUAL'}, ...]（仅返回有标签的维度）
export function tagListOf(sku, index) {
	if (!sku || !index) return [];
	const row = index[sku] || index[String(sku).toUpperCase()] || null;
	if (!row) return [];
	const dimNames = { A: '生命周期', B: '库存健康', C: '经营策略', F: '经营目标' };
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
