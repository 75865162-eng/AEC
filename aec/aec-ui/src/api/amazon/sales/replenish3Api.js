import request from "@/utils/request";

// P3 智能补货与预测联动（三场景 / 逐日模拟 / 最晚发货 / 旺季联动 / 双向预警）
// 后端：aec-amazon  /api/v1/replenish3   网关前缀 /amazon

function queryScenarios(params) {
	return request.get('/amazon/api/v1/replenish3/scenarios', { params });
}

function countByAlert(scenario) {
	return request.get('/amazon/api/v1/replenish3/count', { params: { scenario } });
}

function recalculate(params) {
	return request.post('/amazon/api/v1/replenish3/recalculate', null, { params });
}

function simulateOne(params) {
	return request.get('/amazon/api/v1/replenish3/simulate', { params });
}

export default { queryScenarios, countByAlert, recalculate, simulateOne };
