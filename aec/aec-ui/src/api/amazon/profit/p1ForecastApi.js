import request from "@/utils/request";

// P1 需求预测 + 季节权重（策略中心）

function queryForecasts(params) {
	return request.get('/amazon/api/v1/strategy/forecasts', { params });
}

function recalcForecast(params) {
	return request.post('/amazon/api/v1/strategy/forecast/recalculate', null, { params });
}

function queryWeights() {
	return request.get('/amazon/api/v1/strategy/weights');
}

function getWeight(params) {
	return request.get('/amazon/api/v1/strategy/weight', { params });
}

function saveWeight(data) {
	return request.post('/amazon/api/v1/strategy/weight/save', data);
}

export default { queryForecasts, recalcForecast, queryWeights, getWeight, saveWeight };
