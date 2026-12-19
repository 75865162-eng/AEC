import { ref } from 'vue';
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';

/**
 * 全站「图片列」共享补图缓存。
 * - 只读真实商品主档图片：GET /strategy/product-images?skus=...
 * - 按 SKU 批量合并（每批 60，避免 GET URL 超 8KB 触发 414），缓存 sku -> url（'' = 确认无图，不再重复请求）。
 * - 不补造 URL、不落库、不改业务字段。
 * - 用 version(ref) 驱动：任何 sku 图片落地后 version++，单元格读 version 建立依赖并重渲染。
 */
const imgCache = Object.create(null);   // sku -> url | ''
const requested = Object.create(null);  // 已请求标记
const pending = new Set();
export const skuImageVersion = ref(0);
let timer = null;

function flush() {
	timer = null;
	if (!pending.size) return;
	const batch = Array.from(pending);
	pending.clear();
	for (let i = 0; i < batch.length; i += 60) {
		const chunk = batch.slice(i, i + 60);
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
				imgCache[sku] = url || '';
			}
			skuImageVersion.value++;
		}).catch(() => {
			for (const sku of chunk) imgCache[sku] = '';
			skuImageVersion.value++;
		});
	}
}

export function requestSkuImage(sku) {
	if (!sku) return;
	if (requested[sku]) return;
	requested[sku] = true;
	pending.add(sku);
	if (!timer) timer = setTimeout(flush, 60);
}

export function getSkuImageUrl(sku) {
	if (!sku) return '';
	const u = imgCache[sku];
	return u === undefined ? '' : u;
}
