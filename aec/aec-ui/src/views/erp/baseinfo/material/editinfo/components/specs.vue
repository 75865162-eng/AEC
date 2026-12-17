<template>
	<h3 id="specs" class="tab-scroll">规格信息</h3>
	<!-- 排版与详情页规格信息一致：净品 → 带包装 → 单箱 → 单箱数量 → 海运运费 -->
	<el-form-item label="净品规格" v-if="type=='product'">
		<el-space :size="32">
		<div class="el-input-group-thir">
			<el-input  v-model="dataForms.itemdim.length" @input="dataForms.itemdim.length=CheckInputFloat(dataForms.itemdim.length)" placeholder="长"></el-input>
			<el-input v-model="dataForms.itemdim.width" @input="dataForms.itemdim.width=CheckInputFloat(dataForms.itemdim.width)" placeholder="宽"></el-input>
			<el-input v-model="dataForms.itemdim.height" @input="dataForms.itemdim.height=CheckInputFloat(dataForms.itemdim.height)" placeholder="高">
				<template #append>cm</template>
			</el-input>
		</div>
		<el-input v-model="dataForms.itemdim.weight" @input="dataForms.itemdim.weight=CheckInputFloat(dataForms.itemdim.weight)" placeholder="重">
			<template #append >kg</template>
		</el-input>
		</el-space>
	</el-form-item>
	<el-form-item label="带包装规格">
		<el-space :size="32">
		<div class="el-input-group-thir">
			<el-input  v-model="dataForms.pkgdim.length" @input="dataForms.pkgdim.length=CheckInputFloat(dataForms.pkgdim.length)" placeholder="长"></el-input>
			<el-input v-model="dataForms.pkgdim.width" @input="dataForms.pkgdim.width=CheckInputFloat(dataForms.pkgdim.width)" placeholder="宽"></el-input>
			<el-input v-model="dataForms.pkgdim.height" @input="dataForms.pkgdim.height=CheckInputFloat(dataForms.pkgdim.height)" placeholder="高">
				<template #append>cm</template>
			</el-input>
		</div>
		<el-input v-model="dataForms.pkgdim.weight" @input="dataForms.pkgdim.weight=CheckInputFloat(dataForms.pkgdim.weight)" placeholder="重">
			<template #append >kg</template>
		</el-input>
		</el-space>
	</el-form-item>
	<el-form-item label="单箱规格"  v-if="type=='product'">
		<el-space :size="32">
		<div class="el-input-group-thir">
			<el-input v-model="dataForms.boxdim.length" @input="dataForms.boxdim.length=CheckInputFloat(dataForms.boxdim.length)" placeholder="长"></el-input>
			<el-input v-model="dataForms.boxdim.width" @input="dataForms.boxdim.width=CheckInputFloat(dataForms.boxdim.width)" placeholder="宽"></el-input>
			<el-input v-model="dataForms.boxdim.height" @input="dataForms.boxdim.height=CheckInputFloat(dataForms.boxdim.height)" placeholder="高">
				<template #append>cm</template>
			</el-input>
		</div>
		<el-input v-model="dataForms.boxdim.weight" @input="dataForms.boxdim.weight=CheckInputFloat(dataForms.boxdim.weight)" placeholder="重">
			<template #append >kg</template>
		</el-input>
		</el-space>
	</el-form-item>
	<el-form-item label="单箱数量"  v-if="type=='product'">
		<el-input class="in-wi-24" v-model="dataForms.boxnum" @input="dataForms.boxnum=CheckInputInt(dataForms.boxnum)" placeholder="单箱数量"> </el-input>
	</el-form-item>
	<el-form-item label="海运运费" v-if="type=='product'">
		<el-input class="in-wi-24" v-model="dataForms.seaFreight" @input="dataForms.seaFreight=CheckInputFloat(dataForms.seaFreight)" placeholder="元/公斤">
			<template #append>元/kg</template>
		</el-input>
		<div class="sea-freight-tip">头程运费兜底单价：计费重(max 实重/体积重) × 本单价；留空默认 12</div>
	</el-form-item>
</template>

<script setup>
	import {ArrowDown,Edit} from '@element-plus/icons-vue'
	import {Plus,} from '@icon-park/vue-next';
	import { ref,reactive,onMounted,watch,toRefs } from 'vue';
	import {CheckInputFloat,CheckInputInt} from '@/utils/index.js';
	import {useRouter } from 'vue-router';
	let router = useRouter()
	const type=router.currentRoute.value.query.type;
	let props = defineProps({
	  dataForms:Object
	})
	let {dataForms} =toRefs(props); 
	onMounted(()=>{
		 
	})
		 
</script>

<style scoped>
	/* 提示移到输入框下方，避免与一行式规格字段并排，观感与详情页规格信息一致 */
	.sea-freight-tip { margin-top: 4px; color: #909399; font-size: 12px; line-height: 1.4; }
</style>
