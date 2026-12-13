	import advKeywordsApi from '@/api/amazon/advertisement/report/advKeywordsApi.js';
	import adgroupsStatus from '@/model/amazon/advertisement/status.json';
	import {ElMessage,ElDivider,ElMessageBox} from 'element-plus';
	import {dateFormat,formatFloat,getValue,formatPercent} from '@/utils/index.js';
	import {handleAdvDaysData,formatter} from './common.js';
	import productAnysApi from '@/api/amazon/product/productAnysApi.js';
	import {nextTick} from 'vue';
function handleExtData(state,ress){
	ress.data.forEach(itemext=>{
		state.tableData.records.forEach(items=>{
			 if(items.id==itemext.keywordid){
				 items.ext=itemext;
				 if(itemext.servingStatus){
					 items.servingStatus= adgroupsStatus[itemext.servingStatus];
					 if(items.servingStatus&&itemext.servingStatus&&items.status){
					 	if(items.status.toUpperCase()==itemext.servingStatus.toUpperCase()){
					 		items.servingStatus.ishow=false;
					 	}else{
					 		items.servingStatus.ishow=true;
					 	}
					 }
				 }else{
					 items.servingStatus={};
				 }
			 }
		});
		
	})
}		 
function handleApiData(state,res){
		if(res.data.total>0){
			res.data.records.forEach(item=>{
				formatter(item);
				if(item.status.toUpperCase()=="ENABLED"){
					item.checkstatus=true;
				}else{
					item.checkstatus=false;
				}
			});
		}
		state.tableData.records =  res.data.records;
		state.tableData.total = res.data.total;
		var data=[];
		if(state.tableData.records && state.tableData.records.length>0){
			var profileid=null;
			profileid=state.tableData.records[0].profileid;
			state.tableData.records.forEach(item=>{
				item.servingStatus="loading";
				data.push(item.id);
			});
			//加载各个ext信息
			if(state.queryParams.campaignType.toUpperCase()=="SB"){
				data.forEach(item=>{
					advKeywordsApi.getkeywordsExt(profileid,state.queryParams.campaignType,[item]).then((res)=>{
						handleExtData(state,res);
					});
				});
			}else{
				advKeywordsApi.getkeywordsExt(profileid,state.queryParams.campaignType,data).then((res)=>{
					handleExtData(state,res);
				});
			}
			// 列表异步补拉建议竞价（只读，不写 Amazon；无值/失败保持空，不补零）
			batchLoadSuggestedBids(state.tableData.records);
		}
	}
	
 
export async function handleUpdate(tableRef,state,type,param){
		var rows=tableRef.getSelectionRows();
		var parmadata={ids:[],exts:[]};
		var profileid="";
		if(rows && rows.length>0){
			state.selectionloding=true;
			rows.forEach(item=>{
				if(item.ext){
					parmadata.exts.push(item.ext);
				}else{
					parmadata.ids.push(item.id);
				}
				profileid=item.profileid;
			})
		}else{
			ElMessage.success("请选择至少1行数据");
			return;
		}
		var data=null;
		if(type=="status"){
			data={state:param};
		}
		if(type=="bid"){
			data={bid:param};
		}
		if(type=="status" && param=="DELETE"){
			ElMessageBox.confirm(
				'请确认是否删除？',
				{
				  confirmButtonText: '确认',
				  cancelButtonText: '取消',
				  type: 'warning',
				  callback:(action)=>{
					 if(action=="confirm"){
						  // submitUpdate(state,profileid,type,campaignids,data,()=>{
						 	// state.selectionloding=false;
						 	// state.batch.input=false;
						  // })
						  //删除代码
					 }
				  }
				}
			  )
		}else{
			submitUpdate(state,profileid,type,parmadata,data,()=>{
				state.selectionloding=false;
				state.batch.input=false;
				loadList(state);
			 })
		}
}	
export function loadList(state){
	advKeywordsApi.getKeywordList(state.queryParams).then((res)=>{
		 handleApiData(state,res);
		if(state.queryParams.currentpage==1){
			 if(state.tableData.total>0){
				 advKeywordsApi.getSumAdvKeywords(state.queryParams).then((ress)=>{
					 state.summary=ress.data;
				 });
			 }else{
				 state.summary ={};
			 }
			 
		}
	})
}
 
export function update(state,arrays,callback){
	var addObj = {};
	addObj.keywords=arrays;
	var addstr=JSON.stringify(addObj);
	advKeywordsApi.updateKeywordList(state.queryParams.profileid,state.queryParams.campaignType,{"jsonstr":addstr}).then((res)=>{
		ElMessage.success("操作成功");
		if(callback){
			callback(res);
		}
	}).catch(e=>{
		if(callback){
			callback(e);
		}
	});
}
//更新动作
export function handleSubmitUpdate(state,ftype,row){
		//单独行更新 先去拿最新的数据
		if(row==null){
			return;
		}
		state.bidloading=true;
		var data={ids:[],exts:[]};
		var profileid=null;
		var campaignType=null;
		if(row){
			profileid=row.profileid;
			campaignType=state.queryParams.campaignType;
			if(row.ext){
				data.exts.push(row.ext);
			}else{
				data.ids.push(row.id);
			}
		}else{
			profileid=state.editRow.profileid;
			campaignType=state.queryParams.campaignType;
			if(state.editRow.ext){
				data.exts.push(state.editRow.ext);
			}else{
				data.ids.push(state.editRow.id);
			}
		}
		if(ftype=="status"){
		   row.statusloading=true;
		   if(row.checkstatus){
				row.state="ENABLED";
		   }else{
			   row.state="PAUSED";
		   }
		}
		if(ftype=="bid"){
		    row.bidloading=true;
		}
	     submitUpdate(state,profileid,ftype,data,row,()=>{
			 row.statusloading=false;
			 row.bidloading=false;
			 state.bidVisible=false;
		 })
		
	}

	async function getData(profileid,campaignType,data){
		var campaigns=[];
		await advKeywordsApi.getKeywords(profileid,campaignType,data).then((res)=>{
			campaigns=res.data;
		 });
		 return campaigns;
	}
	//更新动作
	export async function submitUpdate(state,profileid,ftype,paramdata,modifydata,callback){
			//单独行更新 先去拿最新的数据
			var param=[];
			if(paramdata.exts&&paramdata.exts.length>0){
				var myparam=paramdata.exts;
				if(myparam&&myparam.length>0){
				   param=param.concat(myparam);
				}
			}
			if(paramdata.ids&&paramdata.ids.length>0){
				var myparam=await getAdgroupsData(profileid,state.queryParams.campaignType,paramdata);
				if(myparam&&myparam.length>0){
				    param=param.concat(myparam);
				}
			}
			if(param && param.length>0){
				var isok=true;
				param.forEach(item=>{
					if(ftype=="status"){
						 item.state=modifydata.state;
					}
					if(ftype=="bid"){
						 item.bid=modifydata.bid;
					}
				})
				update(state,param,()=>{
					if(ftype!="status"){
						loadList(state);
					}
					 if(callback){
						 callback();
					 }
				});
			}
			
		}
		
 
export function handleExpandChange(state,row,treeNode,resolve){
 	if(state.expandType==""){
 		ElMessage.error("请在右上角先选择数据展开类型！");
 		return;
 	}
 	row.children=[{status:'none',name:'暂无数据！'}];
 	if(state.expandType=="days"){
 		//处理广告周期数据
 		var advData=[];
 		advData=handleAdvDaysData(row,advData);
 		row.children=advData;
 	}
 	
 }
 
 //获取关键词建议竞价（异步加载，不阻塞弹窗；onDone 用于关闭 loading）
 export function loadSuggestedkeywords(row, onDone){
	 row.suggestText="建议竞价加载中......";
	 row.suggestedBid=null;
	 var finish=function(){ if(typeof onDone==='function'){ try{onDone();}catch(e){} } };
	 var fail=function(msg){ row.suggestedBid=null; row.suggestText=msg||"建议竞价暂时无法获取，可手动填写"; finish(); };
	 var profileid=row.profileid;
	 var campaignType=row.campaignType;
	 var param={};
	 if(campaignType=="sp"){
		 var target=[];
		 target.push({"keyword":row.keywordText,"matchType":(row.matchType||'').toUpperCase(),"userselectedKeyword":true});
		  param= {"recommendationType":"KEYWORDS_FOR_ADGROUP",
		              "campaignId":row.campaignId, 
		 			 "adGroupId":row.adGroupId,
		 	         "locale":"zh_CN"};
		 param.targets=target;
		 param.maxRecommendations= 0;
		 advKeywordsApi.getSuggestedkeywords(profileid,campaignType,param).then((res)=>{
		 	 try{
			 	 var data={};
			 	 if(res&&res.data){
			 	     data=JSON.parse(res.data);	
			 		 	 row.suggestedBid={"bid":null,"rangeStart":null,"rangeEnd":null};
			 	 	if(data&&data.keywordTargetList){
			 	 		data.keywordTargetList.forEach(item=>{
			 	 			if(item.bidInfo && item.bidInfo.length>0){
			 	 				item.bidInfo.forEach(info=>{
			 	 					if(info.bid){
			 	 						row.suggestedBid.bid=parseFloat(info.bid)/100.0;
			 	 					}
			 	 					if(info.suggestedBid && info.suggestedBid.rangeStart){
			 	 						row.suggestedBid.rangeStart=parseFloat(info.suggestedBid.rangeStart)/100.0;
			 	 					}
			 	 					if(info.suggestedBid && info.suggestedBid.rangeEnd){
			 	 						row.suggestedBid.rangeEnd=parseFloat(info.suggestedBid.rangeEnd)/100.0;
			 	 					}
			 	 				});
			 	 			} 
			 	 		})
			 	 	}
			 	 }
			 	 finish();
		 	 }catch(e){ fail(); }
		 }).catch(()=>{ fail(); });
	 }else if(campaignType=="hsa"){
		 var list=[];
		 list.push({'keywordText':row.keywordText,'matchType':(row.matchType||'').toLowerCase()});
		advKeywordsApi.getAmzKeywordBid(profileid,campaignType,{"keywords":list}).then((res)=>{
			try{
				var data=JSON.parse(res.data);
				 row.suggestedBid={"bid":null,"rangeStart":null,"rangeEnd":null};
				var result=data.keywordsBidsRecommendationSuccessResults;
				if(result&& result.length>0){
					row.suggestedBid.bid=result[0].recommendedBid.recommended;
					row.suggestedBid.rangeStart=result[0].recommendedBid.rangeStart;
					row.suggestedBid.rangeEnd=result[0].recommendedBid.rangeEnd;
				}
				finish();
			}catch(e){ fail(); }
		}).catch(()=>{ fail(); });
	 }else{
		 fail("该广告类型暂不支持建议竞价，可手动填写");
	 }
	 
 }

// 列表异步补拉建议竞价（只读）：为当前页关键词行填充 suggestedBid。
// 采用单次批量请求（Amazon /sp/targets/keywords/recommendations 支持 targets 数组），
// 响应按 keyword 匹配回填；失败/无值保持空，绝不补零。不写 Amazon、不改竞价。
export function batchLoadSuggestedBids(records){
	 if(!records || !records.length) return;
	 // 列表行字段来自 getKeywordList：含 keywordText/campaignId/adGroupId/profileid，无 keywordId（仅有 id）
	 var spRows=records.filter(row=>row && row.keywordText && String(row.campaignType||'').toLowerCase()=='sp');
	 if(!spRows.length) return;
	 spRows.forEach(row=>{ row.suggestLoading=true; });
	 var profileid=spRows[0].profileid;
	 var campaignId=spRows[0].campaignId;
	 var adGroupId=spRows[0].adGroupId;
	 var targets=spRows.map(row=>({keyword:row.keywordText,matchType:(row.matchType||'').toUpperCase(),userselectedKeyword:true}));
	 var param={recommendationType:'KEYWORDS_FOR_ADGROUP',campaignId:campaignId,adGroupId:adGroupId,locale:'zh_CN',targets:targets,maxRecommendations:0};
	 advKeywordsApi.getSuggestedkeywords(profileid,'sp',param).then((res)=>{
		 try{
			 var data=(res && res.data)?(typeof res.data==='string'?JSON.parse(res.data):res.data):{};
			 var list=(data && data.keywordTargetList)||[];
			 // 按 keyword 建索引（同词不同匹配类型取首条有 bid 的）
			 var byKw={};
			 list.forEach(item=>{
				 if(!item || !item.keyword) return;
				 var bid=null,rs=null,re=null;
				 (item.bidInfo||[]).forEach(info=>{
					 if(info.bid!=null && bid==null) bid=parseFloat(info.bid)/100.0;
					 if(info.suggestedBid){
						 if(info.suggestedBid.rangeStart!=null && rs==null) rs=parseFloat(info.suggestedBid.rangeStart)/100.0;
						 if(info.suggestedBid.rangeEnd!=null && re==null) re=parseFloat(info.suggestedBid.rangeEnd)/100.0;
					 }
				 });
				 byKw[item.keyword]={bid:bid,rangeStart:rs,rangeEnd:re};
			 });
			 spRows.forEach(row=>{
				 row.suggestLoading=false;
				 var hit=byKw[row.keywordText];
				 if(hit && (hit.bid!=null || hit.rangeStart!=null)){
					 row.suggestedBid={bid:hit.bid,rangeStart:hit.rangeStart,rangeEnd:hit.rangeEnd};
				 }else{
					 row.suggestedBid=null;
					 row.suggestText='暂无建议竞价';
				 }
			 });
		 }catch(e){ spRows.forEach(row=>{ row.suggestLoading=false; row.suggestedBid=null; }); }
	 }).catch(()=>{ spRows.forEach(row=>{ row.suggestLoading=false; row.suggestedBid=null; }); });
}

// Excel 批量导入关键词（P1-2）：组装 FormData 调后端，成功后刷新列表
export function importKeywordsExcel(state, campaignType, file, callback){
	const profileid = state.queryParams && state.queryParams.profileid;
	if(!profileid){
		ElMessage.error('请先选择店铺/广告档案');
		return;
	}
	const fd = new FormData();
	fd.append('file', file);
	const campaignid = state.queryParams.campaignid || state.queryParams.campaignId;
	const adgroupid = state.queryParams.adGroupid || state.queryParams.adgroupid;
	if(campaignid) fd.append('campaignId', campaignid);
	if(adgroupid) fd.append('adGroupId', adgroupid);
	advKeywordsApi.importKeywords(profileid, campaignType || 'sp', fd).then((res)=>{
		if(res && res.code==200){
			const d = res.data || {};
			ElMessage.success('导入完成：成功 '+(d.success||0)+' 条，跳过 '+(d.skipped||0)+' 条');
			if(callback) callback();
		}else{
			ElMessage.error((res && res.message) || '导入失败');
		}
	}).catch((e)=>{
		ElMessage.error('导入失败：'+(e && e.message ? e.message : '未知错误'));
	});
}

 