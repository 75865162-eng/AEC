import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';
import { formatSkuImage } from './index';

/**
 * 全站默认规则工具：给任意表格行批量补齐产品图片展示字段（image）。
 * - 只写展示字段 image，不改业务字段、不落库（G-DATA/G-TRACE）。
 * - 图片来自商品主档（StrategyMapper + FileUpload），无图则不写 image，前端显示占位图，不补造 URL。
 * - 防止重复请求：同一批 SKU 只取一次；已带 image 的行不覆盖。
 *
 * @param {Array} rows 表格数据行数组（原地补齐 row.image）
 * @param {Object} opts { skuKey: 'sku', marketKey: 'marketplaceid' }
 * @returns {Promise<Array>} 原 rows（含补齐的 image）
 */
export async function enrichRowsWithImages(rows, opts = {}) {
	if (!Array.isArray(rows) || rows.length === 0) return rows;
	const skuKey = opts.skuKey || 'sku';
	const marketKey = opts.marketKey || 'marketplaceid';
	const skus = [];
	for (const r of rows) {
		const s = r && r[skuKey];
		if (s && skus.indexOf(String(s)) < 0) skus.push(String(s));
	}
	if (skus.length === 0) return rows;
	try {
		// 分批请求：整页 SKU 一次拼进 GET 查询串会超过服务端 URL 上限（8KB）返回 414
		const map = {};
		const BATCH = 60;
		for (let i = 0; i < skus.length; i += BATCH) {
			const chunk = skus.slice(i, i + BATCH);
			const res = await p1StrategyApi.productImages(chunk);
			const d = res && (res.data !== undefined ? res.data : res);
			if (d && typeof d === 'object') Object.assign(map, d);
		}
		for (const r of rows) {
			if (!r || formatSkuImage(r)) continue; // 已有图片字段，不覆盖
			const s = r[skuKey] == null ? '' : String(r[skuKey]);
			const m = r[marketKey] == null ? '' : String(r[marketKey]);
			const url = map[s + '|' + m] || map[s];
			if (url) r.image = url;
		}
	} catch (e) {
		// 补图失败不影响主数据展示（G-DATA：不补造）
	}
	return rows;
}
