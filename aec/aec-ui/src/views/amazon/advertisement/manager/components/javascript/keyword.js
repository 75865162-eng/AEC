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
	//批量竞价调整：按选中行逐行计算目标竞价，再复用 submitUpdate 提交完整 keyword 对象。
	//mode: fixed(调整到) / inc(竞价增加) / dec(竞价减少) / incpct(竞价增加%) / decpct(竞价减少%) / suggested(应用建议竞价)
	//数据真实性：当前竞价或建议竞价缺失(null/'')时跳过该行，不补零；结果保留2位小数，最低0.01。
	export function handleBatchBid(tableRef,state,mode,value,callback){
		var rows=tableRef.getSelectionRows();
		if(!rows||rows.length<=0){ ElMessage.warning("请选择至少1行数据"); return; }
		var bidMap={};          // id -> 目标竞价
		var skipped=[];        // 被跳过的关键词（缺当前竞价/建议竞价）
		var num=Number(value);
		rows.forEach(function(row){
			var id=row.id;
			var cur=row.bid;
			var sug=(row.suggestedBid&&row.suggestedBid.bid!=null)?row.suggestedBid.bid:null;
			var target=null;
			if(mode=='fixed'){
				if(isNaN(num)){ target=null; }
				else{ target=num; }
			}else if(mode=='suggested'){
				target=sug; // 无建议竞价则 null -> 跳过
			}else{
				var c=(cur==null||cur==='')?NaN:Number(cur);
				if(isNaN(c)){ target=null; }
				else if(mode=='inc'){ target=c+num; }
				else if(mode=='dec'){ target=c-num; }
				else if(mode=='incpct'){ target=c*(1+num/100); }
				else if(mode=='decpct'){ target=c*(1-num/100); }
			}
			if(target==null||isNaN(target)||!isFinite(target)){
				skipped.push(row.keywordText||id);
				return;
			}
			target=Math.round(target*100)/100; // 保留2位
			if(target<0.01) target=0.01;        // 亚马逊最低竞价
			bidMap[id]=target;
		});
		var keys=Object.keys(bidMap);
		if(keys.length<=0){
			ElMessage.error("没有可调整的竞价（当前竞价/建议竞价缺失或输入无效），未做修改");
			return;
		}
		var parmadata={ids:[],exts:[]};
		var profileid="";
		rows.forEach(function(item){
			if(bidMap[item.id]==null) return; // 只提交可调整的行
			if(item.ext){ parmadata.exts.push(item.ext); }
			else{ parmadata.ids.push(item.id); }
			profileid=item.profileid;
		});
		state.selectionloding=true;
		var done=function(){
			state.selectionloding=false;
			state.batch.input=false;
			var msg="已批量调整 "+keys.length+" 行竞价";
			if(skipped.length>0) msg+="，跳过 "+skipped.length+" 行（缺当前竞价/建议竞价）";
			ElMessage.success(msg);
			if(callback) callback();
		};
		//bidMap 以 keywordid 为键，submitUpdate 提交前逐行覆盖 bid
		submitUpdate(state,profileid,'bid',parmadata,{bid:null},done,bidMap);
	}

	//更新动作
	export async function submitUpdate(state,profileid,ftype,paramdata,modifydata,callback,bidMap){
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
						 //批量按行调整：bidMap 以 keywordid 为键。命中取该行目标竞价；未命中保留原值不写 null；无 bidMap 走旧逻辑
						 if(bidMap){
							  if(bidMap[item.keywordid]!=null) item.bid=bidMap[item.keywordid];
						 }else{
							  item.bid=modifydata.bid;
						 }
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
// onDone(result) 可选回调：result={matched:命中数, throttled:是否限流, ok:是否成功}，供手动刷新按钮提示。
export function batchLoadSuggestedBids(records,onDone){
	 const finish=(result)=>{ if(typeof onDone==='function'){ try{onDone(result||{matched:0,throttled:false,ok:false});}catch(e){} } };
	 if(!records || !records.length){ finish({matched:0,throttled:false,ok:false,noData:true}); return; }
	 // 列表行字段来自 getKeywordList：含 keywordText/campaignId/adGroupId/profileid，无 keywordId（仅有 id）
	 // 一次只处理同一广告组的一批行： Amazon 建议竞价接口按 adGroupId 维度，混组会被拒绝。
	 var spRows=records.filter(row=>row && row.keywordText && String(row.campaignType||'').toLowerCase()=='sp');
	 if(!spRows.length){ finish({matched:0,throttled:false,ok:false,noData:true}); return; }
	 var groups={};
	 spRows.forEach(row=>{ var key=(row.profileid||'')+'|'+(row.campaignId||'')+'|'+(row.adGroupId||''); (groups[key]=groups[key]||[]).push(row); });
	 var keys=Object.keys(groups);
	 var totalMatched=0,anyThrottled=false,anyOk=false,finished=0;
	 // 逐组串行请求，组间间隔 350ms，降低 Amazon 限流概率
	 keys.forEach((key,gi)=>{
		 setTimeout(()=>{
			 var rows=groups[key];
			 rows.forEach(row=>{ row.suggestLoading=true; });
			 var profileid=rows[0].profileid;
			 var campaignId=rows[0].campaignId;
			 var adGroupId=rows[0].adGroupId;
			 var targets=rows.map(row=>({keyword:row.keywordText,matchType:(row.matchType||'').toUpperCase(),userselectedKeyword:true}));
			 var param={recommendationType:'KEYWORDS_FOR_ADGROUP',campaignId:campaignId,adGroupId:adGroupId,locale:'zh_CN',targets:targets,maxRecommendations:0};
			 var doneOne=(res)=>{
				 try{
					 // 后端包裹：code!=200 时 data 可能为 {message:'Too Many Requests'}
					 var bizCode=(res && res.code!=null)?res.code:200;
					 var raw=res && res.data;
					 var data=(raw)?(typeof raw==='string'?JSON.parse(raw):raw):{};
					 var throttled=(bizCode!=200)||/too many requests|throttl/i.test(JSON.stringify(data||{}));
					 var list=(!throttled && data && data.keywordTargetList)||[];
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
					 rows.forEach(row=>{
						 row.suggestLoading=false;
						 var hit=byKw[row.keywordText];
						 if(hit && (hit.bid!=null || hit.rangeStart!=null)){
							 row.suggestedBid={bid:hit.bid,rangeStart:hit.rangeStart,rangeEnd:hit.rangeEnd};
							 totalMatched++;
						 }else{
							 row.suggestedBid=null;
							 row.suggestText=throttled?'建议竞价请求被限流，请稍后重试':'暂无建议竞价';
						 }
					 });
					 if(throttled) anyThrottled=true; else anyOk=true;
				 }catch(e){ rows.forEach(row=>{ row.suggestLoading=false; row.suggestedBid=null; }); }
				 finished++;
				 if(finished>=keys.length) finish({matched:totalMatched,throttled:anyThrottled,ok:anyOk});
			 };
			 advKeywordsApi.getSuggestedkeywords(profileid,'sp',param).then(doneOne).catch(()=>{
				 rows.forEach(row=>{ row.suggestLoading=false; row.suggestedBid=null; row.suggestText='建议竞价加载失败，请点列头刷新重试'; });
				 finished++;
				 if(finished>=keys.length) finish({matched:totalMatched,throttled:anyThrottled,ok:anyOk});
			 });
		 },gi*350);
	 });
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

 