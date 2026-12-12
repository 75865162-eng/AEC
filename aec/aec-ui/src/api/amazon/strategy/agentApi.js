import request from "@/utils/request";

// P4 经营决策 Agent（影子模式）
// 后端：aec-amazon  /api/v1/agent   网关前缀 /amazon
// 安全底线：所有接口只产出 SHADOW 草稿与留痕，不写亚马逊/不下采购单/不改规则

function decide(params) {
	return request.get('/amazon/api/v1/agent/decide', { params });
}

function daily(params) {
	return request.post('/amazon/api/v1/agent/daily', null, { params });
}

function records(params) {
	return request.get('/amazon/api/v1/agent/records', { params });
}

function kpi(params) {
	return request.get('/amazon/api/v1/agent/kpi', { params });
}

function reject(params) {
	return request.post('/amazon/api/v1/agent/reject', null, { params });
}

function learning(params) {
	return request.get('/amazon/api/v1/agent/learning', { params });
}

export default { decide, daily, records, kpi, reject, learning };
