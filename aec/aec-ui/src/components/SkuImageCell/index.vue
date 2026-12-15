<template>
	<div class="sku-cell" :title="skuText">
		<img v-if="src" :src="src" class="sku-thumb" @error="onImgError" />
		<img v-else :src="$require('empty/noimage40.png')" class="sku-thumb" />
		<span class="sku-text">{{ skuText }}</span>
	</div>
</template>

<script>
import { formatSkuImage } from '@/utils/index';

/**
 * 全站默认规则组件：SKU 列左侧默认展示产品图片。
 * - 图片地址用 formatSkuImage 统一解析（后端已转可访问 URL），无值显示占位图，不补造 URL。
 * - 仅展示，不改数据；任何含 SKU 的表格都可直接复用本组件替代裸 SKU 列。
 */
export default {
	name: 'SkuImageCell',
	props: {
		row: { type: Object, default: () => ({}) },
		// 自定义 SKU 文本，默认取 row.sku
		sku: { type: [String, Number], default: null },
		// 自定义图片字段名（默认走 formatSkuImage 的多字段兼容）
		imageField: { type: String, default: '' },
		width: { type: Number, default: 34 }
	},
	data() {
		// 占位图走模板 $require；此处不调用原生 require（Vite 生产构建会报 require is not defined，导致整表崩溃）
		return { broken: false };
	},
	computed: {
		skuText() {
			if (this.sku !== null && this.sku !== undefined && this.sku !== '') return this.sku;
			const r = this.row || {};
			return r.sku || r.msku || r.parentasin || r.asin || '';
		},
		src() {
			if (this.broken) return '';
			if (this.imageField && this.row) return this.row[this.imageField] || '';
			return formatSkuImage(this.row);
		}
	},
	methods: {
		onImgError() { this.broken = true; }
	}
};
</script>

<style scoped>
.sku-cell { display: flex; align-items: center; gap: 6px; min-width: 0; }
.sku-thumb { width: 34px; height: 34px; object-fit: cover; border-radius: 3px; flex-shrink: 0; background: #f5f7fa; }
.sku-text { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
