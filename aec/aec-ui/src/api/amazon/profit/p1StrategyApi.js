import request from "@/utils/request";

// P1 商品经营策略：库存健康 + 经营标签

function queryHealth(params) {
	return request.get('/amazon/api/v1/strategy/health', { params });
}
function queryTags(params) {
	return request.get('/amazon/api/v1/strategy/tags', { params });
}
function recalculate(dryRun) {
	return request.post('/amazon/api/v1/strategy/recalculate', null, { params: { dryRun } });
}

export default { queryHealth, queryTags, recalculate };
