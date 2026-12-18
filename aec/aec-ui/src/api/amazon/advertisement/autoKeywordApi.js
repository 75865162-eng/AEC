import request from "@/utils/request";

// 自动加词（搜索词转精准加投）规则 API

function list(profileid, ruleState) {
	return request.get('/amazonadv/api/v1/autoKeyword/list', { params: { profileid, ruleState } });
}
function get(id) {
	return request.get('/amazonadv/api/v1/autoKeyword/get', { params: { id } });
}
function save(data) {
	return request.post('/amazonadv/api/v1/autoKeyword/save', data);
}
function remove(id) {
	return request.post('/amazonadv/api/v1/autoKeyword/delete', null, { params: { id } });
}
function execute(ruleId) {
	return request.post('/amazonadv/api/v1/autoKeyword/execute', null, { params: { ruleId } });
}
function preview(ruleId) {
	return request.post('/amazonadv/api/v1/autoKeyword/preview', null, { params: { ruleId } });
}
function executeCandidates(ruleId, candidateKeys) {
	return request.post('/amazonadv/api/v1/autoKeyword/executeCandidates', { ruleId, candidateKeys });
}
function retryFailed(logIds) {
	return request.post('/amazonadv/api/v1/autoKeyword/retryFailed', { logIds });
}
function logs(params) {
	return request.get('/amazonadv/api/v1/autoKeyword/logs', { params });
}

export default { list, get, save, remove, execute, preview, executeCandidates, retryFailed, logs };
