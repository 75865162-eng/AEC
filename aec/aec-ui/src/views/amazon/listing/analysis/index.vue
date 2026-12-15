<template>
	<div class="gird-line-head el-white-bg">
		<div class="flex-center">
			<el-space>
		<Group @change="groupChange" ref="groupRef"  :init="true"/>
		<el-input v-model="queryParams.search" clearable @clear="handleQuery" v-debounce-input="handleQuery"  placeholder="请输入" class="input-with-select">
			<template #prepend>
				<el-select v-model="queryParams.ftype" @change='handleQuery' style="width:100px;" placeholder="SKU">
					<el-option label="平台SKU" value="sku">平台SKU</el-option>
					<el-option label="ASIN" value="asin">ASIN</el-option>
					<el-option label="本地SKU" value="msku">本地SKU</el-option>
					<el-option label="商品名称" value="name">商品名称</el-option>
					<el-option label="子SKU" value="childsku">子SKU</el-option>
					<el-option label="子ASIN" value="childasin">子ASIN</el-option>
					<el-option label="父ASIN" value="parentasin">父ASIN</el-option>
				</el-select>
			</template>
			<template #append>
					<el-button @click="handleQuery">
						<el-icon class="font-base ic-cen">
							<search />
						</el-icon>
			 </el-button>
				</template>
			</el-input>
			</el-space>
		</div>
		<Helper name="商品分析" />
		
	</div>
	<!--  -->
	<div class="grid-content">
	<div class="left-content el-white-bg ">
		<div class="con-header">
		<h4>SKU列表</h4>
		<el-dropdown trigger="click" >
			<el-button link class="sort-btn" title="排序">
				<SortOne theme="outline" size="16" :strokeWidth="3"/>
			</el-button>
			<template #dropdown>
				<ul class="sortdropdowntitle">
					<li class="font-extraSmall">排序依据</li>
				</ul>
				<div class="sort-scroll">
					<ul class="sortdropdown">
						<li v-for="item in rankData" @click="rankChange(item.value)" :class="{r_active:currentRank==item.value}">{{item.name}}</li>
					</ul>
				</div>
				<ul class="sortdropdowntitle">
					<li class="font-extraSmall">排序顺序</li>
				</ul>
				<ul class="sortdropdown">
					<li v-for="item in soltData" @click="soltChange(item.value)" :class="{r_active:currentSolt==item.value}">{{item.name}}</li>
				</ul>
			</template>
		</el-dropdown>
		</div>
		 <el-scrollbar style="height:calc(100vh - 280px)">
			 <div  >
			<ul class="sku-list" v-infinite-scroll="load">
			 <li class="pointer sku-item" v-for="item in tableData" @click="selectSku(item)" :class="{'active':item.active}">
			 <div class="sku-img">
				 <img v-if="item.image" :src="item.image" class="sku-thumb" />
				 <img v-else :src="$require('empty/noimage40.png')" class="sku-thumb" />
			 </div>
			 <div class="sku-info">
			 <div class="sku-code">{{item.sku}}</div>
			 <div class="font-extraSmall">ASIN：{{item.asin}}</div>
			 <div v-if="showmarket" class="font-extraSmall">{{item.groupname}}-{{item.marketname}}</div>
			 </div>
			 </li>	
			</ul>
			</div>
		</el-scrollbar>
		<pagination
		  v-if="total > 0"
		  :total="total"
		  layout="total,prev,next"
		  v-model:page="queryParams.currentpage"
		  v-model:limit="queryParams.pagesize"
		  @pagination="handleQuery"
		/>
	</div>
	
	<div class="right-content">
		<el-scrollbar class="screen-height gary-bg">
			<DataDeatils ref="dataDeatilsRef"/>
		</el-scrollbar>
	</div>
	</div>
</template>

<script>
	export default{ name:"趋势分析" };
</script>
<script setup>
	import {Help,SortOne} from '@icon-park/vue-next';
	import {Search,ArrowDown,} from '@element-plus/icons-vue';
	import DataDeatils from"./components/data_deatils.vue"
	import Group from '@/components/header/group.vue';
	import {ref,reactive,toRefs,onMounted}from"vue";
	import { useRoute,useRouter } from 'vue-router'
	import productAnysApi from '@/api/amazon/product/productAnysApi.js';
	let router = useRouter();
	let dataDeatilsRef=ref();
	const groupRef =ref();
	let state=reactive({
		tableData:[],
		total:10,
		showmarket:false,
		// 默认按近7日销量降序展示 SKU（销量越高越靠前）
		currentRank:'sumweek',
		currentSolt:'desc',
		queryParams:{
		pagesize:10,
		currentpage:1,
		ftype:'sku',
		search:'',
		sort:'sumweek',
		order:'desc'
	}
	})
	const groupid = router.currentRoute.value.query.groupid;
	const marketplaceid = router.currentRoute.value.query.marketplaceid;
	const sku = router.currentRoute.value.query.sku;
	const ftypeQuery = router.currentRoute.value.query.ftype;
	let rankData=reactive([
		{name:'销量',value:'sumweek'},
		{name:'点击率',value:'advctr'},
		{name:'转化率',value:'sessionrate'},
		{name:'毛利润',value:'profits'},
	]);
	let soltData=reactive([{name:'从高到低',value:'desc'},{name:'从低到高',value:'asc'}]);
	let {tableData,total,queryParams,showmarket,currentRank,currentSolt} =toRefs(state);
	let load = () => {
	  console.log("滚动加载数据方法")
	}
	onMounted(()=>{
	    if(sku){
			state.queryParams.search=sku;
			// 支持从问题工作台按 ASIN 定位；未指定则沿用默认 SKU 匹配
			if(ftypeQuery){ state.queryParams.ftype=ftypeQuery; }
			groupRef.value.init(groupid,marketplaceid);
		}else{
			groupRef.value.init(null,null);
		}
	})
	//排序依据
	function rankChange(val){
		state.currentRank=val;
		state.queryParams.sort=val;
		state.queryParams.order=state.currentSolt;
		state.queryParams.currentpage=1;
		handleQuery();
	}
	//排序顺序
	function soltChange(val){
		state.currentSolt=val;
		state.queryParams.sort=state.currentRank;
		state.queryParams.order=val;
		state.queryParams.currentpage=1;
		handleQuery();
	}
	function selectSku(row){
		state.tableData.forEach((item)=>{
			item.active = false;
		})
		row.active = true;
		dataDeatilsRef.value.show(row);
	}
	function groupChange(obj){
				state.queryParams.groupid=obj.groupid;
				state.queryParams.marketplaceid=obj.marketplaceid;
				if(state.queryParams.groupid&&state.queryParams.marketplaceid){
					state.showmarket=false;
				}else{
					state.showmarket=true;
				}
				handleQuery();
	}
	function handleQuery(){
		productAnysApi.productAsinList(state.queryParams).then((res)=>{
			state.tableData=res.data.records;
			state.total=res.data.total;
			if(state.total>0){
				selectSku(res.data.records[0]);
			}
		});
	}
	 
</script>

<style scoped="scoped">
	.grid-content{
		display: flex;
	}
	.con-header{
		margin:16px 24px;
		display: flex;
		align-items: center;
		justify-content: space-between;
	}
	.con-header h4{
		margin-top:16px;
	}
	.con-header .sort-btn{
		padding:4px;
		height:auto;
		color:var(--el-text-color-regular);
	}
	.sku-list li{
		padding:12px 16px 12px 24px;
	}
	.sku-list li.active{
		background-color: var(--el-bg-color);
		border-left:3px solid var(--el-color-primary)
	}
	.sku-item{
		display: flex;
		align-items: flex-start;
	}
	.sku-img{
		flex: 0 0 auto;
		width: 40px;
		height: 40px;
		margin-right: 8px;
	}
	.sku-thumb{
		width: 40px;
		height: 40px;
		display: block;
		object-fit: cover;
	}
	.sku-info{
		flex: 1;
		min-width: 0;
	}
	.sku-code{
		color: var(--el-text-color-primary);
	}
  .right-content{
	  flex:1;
  }
 .screen-height{
	   height:calc(100vh - 108px); 
  }
  .left-content{
	  width: 260px;
  }
</style>

<style>
	/* 排序下拉内容渲染在 body，需全局样式 */
	.sortdropdowntitle li{
		padding:5px;
		border-bottom:solid 1px #dedede;
	}
	.sortdropdown li{
		padding:10px 16px;
		cursor: pointer;
	}
	.sortdropdown li:hover,
	.sortdropdown li.r_active{
		background-color: var(--el-dropdown-menuItem-hover-fill);
		color: var(--el-dropdown-menuItem-hover-color);
	}
	.sort-scroll{
		max-height:240px;
		overflow-y:auto;
	}
</style>
