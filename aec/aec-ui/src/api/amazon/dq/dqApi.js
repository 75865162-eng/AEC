import request from "@/utils/request";

// 全站数据质量与状态监测中心（Data Health Center）

function overview() {
	return request.get('/amazon/api/v1/dq/overview');
}
function issues(params) {
	return request.get('/amazon/api/v1/dq/issues', { params });
}
function issuesPage(params) {
	return request.get('/amazon/api/v1/dq/issues/page', { params });
}
function evidence(issueKey) {
	return request.get('/amazon/api/v1/dq/issues/' + encodeURIComponent(issueKey) + '/evidence');
}
function rules(params) {
	return request.get('/amazon/api/v1/dq/rules', { params });
}
function scan(params) {
	return request.get('/amazon/api/v1/dq/scan', { params });
}
function formulas(params) {
	return request.get('/amazon/api/v1/dq/formulas', { params });
}
function syncChain(params) {
	return request.get('/amazon/api/v1/dq/sync-chain', { params });
}
function refreshSyncChain(limit) {
	return request.post('/amazon/api/v1/dq/sync-chain/refresh', null, { params: { limit } });
}
function updateStatus(issueKey, status, assignedUserId) {
	return request.post('/amazon/api/v1/dq/issues/' + encodeURIComponent(issueKey) + '/status', null, {
		params: { status, assignedUserId }
	});
}
// 首页补录闭环
function repairCapability(ruleCode) {
	return request.get('/amazon/api/v1/dq/repair-capability', { params: { ruleCode } });
}
function repairPreview(issueKey) {
	return request.get('/amazon/api/v1/dq/repair-preview', { params: { issueKey } });
}
function repair(issueKey, values, operator) {
	return request.post('/amazon/api/v1/dq/repair', values || {}, {
		params: { issueKey, operator }
	});
}
function repairLog(issueKey) {
	return request.get('/amazon/api/v1/dq/repair-log', { params: { issueKey } });
}

export default { overview, issues, issuesPage, evidence, rules, scan, formulas, syncChain, refreshSyncChain, updateStatus, repairCapability, repairPreview, repair, repairLog };
