import { reactive } from 'vue';
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';

/**
 * 全站「图片列」共享补图缓存（独立图片列使用）。
 * - 只读获取真实商品主档图片：GET /strategy/product-images?skus=...
 * - 按 SKU 批量合并请求（同一批渲染只发一次），缓存 sku -> url（'' 表示无图，不再重复请求）。
 * - 不补造 URL、不落库、不改业务字段；无图由单元格显示统一占位图。
 */
export const skuImageCache = reactive(Object.create(null)); // sku -> url | ''（''=确认无图）
const requested = Object.create(null);                      // 已请求标记（含确认无图）
const pending = new Set();                                  // 待请求的 sku
let timer = null;

function flush() {
	timer = null;
	if (!pending.size) return;
	const batch = Array.from(pending);
	pending.clear();
	// 分块请求，避免 SKU 过多导致 URL 过长（每批 100）
	const size = 100;
	for (let i = 0; i < batch.length; i += size) {
		const chunk = batch.slice(i, i + size);
		p1StrategyApi.productImages(chunk).then(res => {
			const d = (res && (res.data !== undefined ? res.data : res)) || {};
			for (const sku of chunk) {
				let url = '';
				if (d[sku]) url = d[sku];
				else {
					const prefix = sku + '|';
					for (const k of Object.keys(d)) {
						if (k.indexOf(prefix) === 0) { url = d[k]; break; }
					}
				}
				skuImageCache[sku] = url || '';
			}
		}).catch(() => {
			for (const sku of chunk) skuImageCache[sku] = '';
		});
	}
}

/** 请求单个 SKU 的图片（批量合并、去重）。 */
export function requestSkuImage(sku) {
	if (!sku) return;
	if (requested[sku]) return;
	requested[sku] = true;
	pending.add(sku);
	if (!timer) timer = setTimeout(flush, 60);
}

/** 取缓存 URL；未加载完成返回 ''。组件 computed 读取 skuImageCache 建立响应式依赖后会自动重渲染。 */
export function getSkuImageUrl(sku) {
	if (!sku) return '';
	const u = skuImageCache[sku];
	return u === undefined ? '' : u;
}
