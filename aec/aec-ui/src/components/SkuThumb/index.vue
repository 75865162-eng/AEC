<template>
	<div class="sku-thumb-cell" :title="skuText">
		<img v-if="src && !broken" :src="src" class="sku-thumb-img" @error="onError" />
		<img v-else :src="emptyImg" class="sku-thumb-img" />
	</div>
</template>

<script>
import { skuImageCache, requestSkuImage } from '@/utils/skuImageStore';
import { formatSkuImage } from '@/utils/index';
import emptyImg from '@/assets/image/empty/noimage40.png';

/**
 * 独立「图片列」单元格：左侧/单独列展示 SKU 对应的商品图片。
 * 取值优先级：行内图片字段(image/pimage/...) > 按 SKU 从共享缓存取真实主档图片。
 * 无图显示统一占位图，不补造 URL；图片加载失败自动降级占位。
 * props.skuFields 指定行内哪些字段是 SKU（默认覆盖全站常见命名）。
 */
export default {
	name: 'SkuThumb',
	props: {
		row: { type: Object, default: () => ({}) },
		skuFields: { type: Array, default: () => [] },
		width: { type: Number, default: 34 }
	},
	data() {
		return { broken: false, emptyImg, cache: skuImageCache };
	},
	watch: {
		skuText() { this.broken = false; }
	},
	computed: {
		skuText() {
			const r = this.row || {};
			const fields = this.skuFields.length ? this.skuFields
				: ['sku', 'msku', 'parentasin', 'asin', 'objectId', 'promotedSku', 'advertisedSku', 'purchasedAsin', 'sku_from', 'sku_to'];
			for (const f of fields) {
				const v = r[f];
				if (v !== null && v !== undefined && v !== '') return String(v);
			}
			return '';
		},
		src() {
			const r = this.row || {};
			const direct = formatSkuImage(r);
			if (direct) return direct;
			const sku = this.skuText;
			if (!sku) return '';
			// 建立响应式依赖：读取缓存（未加载时 requestSkuImage 会在渲染后批量拉取）
			const cached = this.cache[sku];
			if (cached === undefined) requestSkuImage(sku);
			return cached || '';
		}
	},
	methods: {
		onError() { this.broken = true; }
	}
};
</script>

<style scoped>
.sku-thumb-cell { display: flex; align-items: center; justify-content: center; }
.sku-thumb-img { width: 34px; height: 34px; object-fit: cover; border-radius: 3px; background: #f5f7fa; }
</style>
