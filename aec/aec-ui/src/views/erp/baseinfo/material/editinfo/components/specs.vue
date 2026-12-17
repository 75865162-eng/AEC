<template>
	<h3 id="specs" class="tab-scroll">规格信息</h3>
	<!-- 排版与详情页规格信息一致：el-descriptions 左标签 + 右内容、整块边框对齐；字段保持可编辑 -->
	<el-descriptions :column="1" size="default" class="specs-desc">
		<el-descriptions-item label="净品规格" :span="2" v-if="type=='product'">
			<el-space :size="32">
				<div class="el-input-group-thir">
					<el-input v-model="dataForms.itemdim.length" @input="dataForms.itemdim.length=CheckInputFloat(dataForms.itemdim.length)" placeholder="长"></el-input>
					<el-input v-model="dataForms.itemdim.width" @input="dataForms.itemdim.width=CheckInputFloat(dataForms.itemdim.width)" placeholder="宽"></el-input>
					<el-input v-model="dataForms.itemdim.height" @input="dataForms.itemdim.height=CheckInputFloat(dataForms.itemdim.height)" placeholder="高">
						<template #append>cm</template>
					</el-input>
				</div>
				<el-input v-model="dataForms.itemdim.weight" @input="dataForms.itemdim.weight=CheckInputFloat(dataForms.itemdim.weight)" placeholder="重">
					<template #append>kg</template>
				</el-input>
			</el-space>
		</el-descriptions-item>
		<el-descriptions-item label="带包装规格" :span="2">
			<el-space :size="32">
				<div class="el-input-group-thir">
					<el-input v-model="dataForms.pkgdim.length" @input="dataForms.pkgdim.length=CheckInputFloat(dataForms.pkgdim.length)" placeholder="长"></el-input>
					<el-input v-model="dataForms.pkgdim.width" @input="dataForms.pkgdim.width=CheckInputFloat(dataForms.pkgdim.width)" placeholder="宽"></el-input>
					<el-input v-model="dataForms.pkgdim.height" @input="dataForms.pkgdim.height=CheckInputFloat(dataForms.pkgdim.height)" placeholder="高">
						<template #append>cm</template>
					</el-input>
				</div>
				<el-input v-model="dataForms.pkgdim.weight" @input="dataForms.pkgdim.weight=CheckInputFloat(dataForms.pkgdim.weight)" placeholder="重">
					<template #append>kg</template>
				</el-input>
			</el-space>
		</el-descriptions-item>
		<el-descriptions-item label="单箱规格" :span="2" v-if="type=='product'">
			<el-space :size="32">
				<div class="el-input-group-thir">
					<el-input v-model="dataForms.boxdim.length" @input="dataForms.boxdim.length=CheckInputFloat(dataForms.boxdim.length)" placeholder="长"></el-input>
					<el-input v-model="dataForms.boxdim.width" @input="dataForms.boxdim.width=CheckInputFloat(dataForms.boxdim.width)" placeholder="宽"></el-input>
					<el-input v-model="dataForms.boxdim.height" @input="dataForms.boxdim.height=CheckInputFloat(dataForms.boxdim.height)" placeholder="高">
						<template #append>cm</template>
					</el-input>
				</div>
				<el-input v-model="dataForms.boxdim.weight" @input="dataForms.boxdim.weight=CheckInputFloat(dataForms.boxdim.weight)" placeholder="重">
					<template #append>kg</template>
				</el-input>
			</el-space>
		</el-descriptions-item>
		<el-descriptions-item label="单箱数量" :span="2" v-if="type=='product'">
			<el-input class="in-wi-24" v-model="dataForms.boxnum" @input="dataForms.boxnum=CheckInputInt(dataForms.boxnum)" placeholder="单箱数量"></el-input>
		</el-descriptions-item>
		<el-descriptions-item label="海运运费" :span="2" v-if="type=='product'">
			<el-space :size="16">
				<el-input class="in-wi-24" v-model="dataForms.seaFreight" @input="dataForms.seaFreight=CheckInputFloat(dataForms.seaFreight)" placeholder="元/公斤">
					<template #append>元/kg</template>
				</el-input>
				<span class="freight-hint">留空默认 12</span>
			</el-space>
			<!-- 取大值实时计算：与后端利润引擎口径完全一致 -->
			<div class="freight-calc">
				<span>实重 <b>{{ realWeight }} kg</b></span>
				<span class="sep">｜</span>
				<span>体积重 <b>{{ volumeWeight }} kg</b>（长×宽×高÷5000）</span>
				<span class="sep">｜</span>
				<span>计费重(取大) <b class="hl">{{ chargeWeight }} kg</b></span>
				<span class="sep">｜</span>
				<span>× 单价 {{ price }} 元/kg = </span>
				<span class="amt">头程运费 ¥{{ freightAmount }}</span>
			</div>
			<div class="freight-note">计费重取「带包装实重」与「体积重」的较大值；此金额与利润试算头程运费口径一致。</div>
			<div class="freight-note" v-if="dataForms.estimatedFreight">已维护的预估头程运费（导入/存储值）：¥{{ Number(dataForms.estimatedFreight).toFixed(2) }} /个；留空时以上方实时试算为准。</div>
		</el-descriptions-item>
	</el-descriptions>
</template>

<script setup>
	import { ref, reactive, onMounted, watch, toRefs, computed } from 'vue';
	import { CheckInputFloat, CheckInputInt } from '@/utils/index.js';
	import { useRouter } from 'vue-router';
	let router = useRouter();
	const type = router.currentRoute.value.query.type;
	let props = defineProps({
	  dataForms: Object
	})
	let { dataForms } = toRefs(props);

	// 只接受 >0 的数字，空/非数字按 0 处理（与后端 IS NOT NULL AND > 0 的兜底口径一致）
	const num = (v) => {
		const n = Number(v);
		return isFinite(n) && n > 0 ? n : 0;
	};
	// 实重：带包装规格重量
	const realWeight = computed(() => num(dataForms.value?.pkgdim?.weight));
	// 体积重：长×宽×高/5000，四舍五入 4 位（与后端 ROUND(...,4) 一致）
	const volumeWeight = computed(() => {
		const d = dataForms.value?.pkgdim || {};
		const v = num(d.length) * num(d.width) * num(d.height) / 5000;
		return Math.round(v * 10000) / 10000;
	});
	// 计费重：取大值（与后端 GREATEST(实重, 体积重) 一致）
	const chargeWeight = computed(() => Math.max(realWeight.value, volumeWeight.value));
	// 海运运费单价：留空默认 12
	const price = computed(() => {
		const p = num(dataForms.value?.seaFreight);
		return p > 0 ? p : 12;
	});
	// 头程运费金额 = 计费重 × 单价，保留 2 位
	const freightAmount = computed(() => Math.round(chargeWeight.value * price.value * 100) / 100);
</script>

<style scoped>
	.specs-desc { width: 100%; }
	.freight-hint { color: #909399; font-size: 12px; }
	.freight-calc {
		margin-top: 8px;
		padding: 8px 12px;
		background: #f5f7fa;
		border-radius: 4px;
		font-size: 12px;
		color: #606266;
		line-height: 1.8;
	}
	.freight-calc b { color: #303133; }
	.freight-calc .hl { color: #409eff; }
	.freight-calc .sep { color: #dcdfe6; margin: 0 6px; }
	.freight-calc .amt { color: #f56c6c; font-weight: 600; font-size: 13px; }
	.freight-note { margin-top: 4px; color: #909399; font-size: 12px; }
</style>
