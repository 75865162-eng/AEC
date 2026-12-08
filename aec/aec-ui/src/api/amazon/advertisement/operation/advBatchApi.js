import request from "@/utils/request.js";

const PREFIX = '/amazonadv/api/v1/advBatchCenter';

// 创建任务（multipart 上传，支持多文件/文件夹/ZIP）
function createTask(formData){
	return request.post(PREFIX + '/create', formData, {headers:{'Content-Type':'multipart/form-data'}});
}

// 任务列表
function listTasks(params){
	return request.get(PREFIX + '/list', {params});
}

// 任务详情
function getTask(taskId){
	return request.get(PREFIX + '/' + taskId);
}

// 修改预览（筛选）
function preview(taskId, params){
	return request.get(PREFIX + '/' + taskId + '/preview', {params});
}

// 勾选/排除（异常行服务端强制不可勾选）
function select(taskId, selections){
	return request.post(PREFIX + '/' + taskId + '/select', selections);
}

// 改值重新校验
function revalidate(taskId, itemId, params){
	return request.post(PREFIX + '/' + taskId + '/revalidate/' + itemId, null, {params});
}

// 人工确认执行
function confirm(taskId){
	return request.post(PREFIX + '/' + taskId + '/confirm');
}

// 取消任务
function cancel(taskId){
	return request.post(PREFIX + '/' + taskId + '/cancel');
}

// 重新执行失败项
function retry(taskId){
	return request.post(PREFIX + '/' + taskId + '/retry');
}

// 执行报告
function report(taskId){
	return request.get(PREFIX + '/' + taskId + '/report');
}

// 导出报告 blob
function exportReport(taskId, type){
	return request.get(PREFIX + '/' + taskId + '/export', {params:{type}, responseType:'blob'});
}

// Excel 标准模板 blob
function downloadTemplate(){
	return request.get(PREFIX + '/template', {responseType:'blob'});
}

// 字段映射列表/保存
function listMappings(){
	return request.get(PREFIX + '/mapping/list');
}
function saveMapping(params){
	return request.post(PREFIX + '/mapping/save', null, {params});
}

export default {
	createTask, listTasks, getTask, preview, select, revalidate, confirm, cancel,
	retry, report, exportReport, downloadTemplate, listMappings, saveMapping
};
