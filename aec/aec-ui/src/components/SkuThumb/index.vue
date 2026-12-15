<template>
	<div class="sku-thumb-cell" :title="skuText">
		<img v-if="src && !broken" :src="src" class="sku-thumb-img" @error="onError" />
		<img v-else :src="emptyImg" class="sku-thumb-img" />
	</div>
</template>

<script>
import { skuImageVersion, requestSkuImage, getSkuImageUrl } from '@/utils/skuImageStore';
import { formatSkuImage } from '@/utils/index';
import emptyImg from '@/assets/image/empty/noimage40.png';

/**
 * 独立「图片列」单元格。
 * 取值优先级：
 *   1) 行内图片字段（image/pimage/...）——仅当是 http(s)/data/以 / 开头的路径时采用；
 *      纯数字（t_picture.id）视为无效值，走第 2 步，避免把 id 当 URL 造成破图。
 *   2) 按 SKU 从共享缓存取真实主档图片（skuFields 指定哪些字段是 SKU）。
 * 无图显示统一占位图，不补造 URL；加载失败自动降级占位。
 */
export default {
	name: 'SkuThumb',
	props: {
		row: { type: Object, default: () => ({}) },
		skuFields: { type: Array, default: () => [] },
		width: { type: Number, default: 34 }
	},
	data() {
		return { broken: false, emptyImg };
	},
	computed: {
		ver() { return skuImageVersion.value; }, // 响应式依赖：补图落地后重算 src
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
			void this.ver; // 建立响应式依赖
			const r = this.row || {};
			const direct = formatSkuImage(r);
			if (direct && /^(https?:\/\/|data:|\/)/i.test(String(direct))) return direct;
			const sku = this.skuText;
			if (!sku) return '';
			requestSkuImage(sku);
			return getSkuImageUrl(sku);
		}
	},
	watch: {
		skuText() { this.broken = false; },
		src() { this.broken = false; }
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
