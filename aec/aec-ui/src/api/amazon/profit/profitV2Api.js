import request from "@/utils/request";

// 统一利润引擎 v2（P0 可信数据底座）

// 查询统一利润结果 v2
function query(params) {
	return request.get('/amazon/api/v1/profit/v2/query', { params });
}

// 从源表重算（默认 dryRun 只算不写；写库须显式传 false）
function recalculate(dryRun, calcVersion) {
	return request.post('/amazon/api/v1/profit/v2/recalculate', null, {
		params: { dryRun, calcVersion }
	});
}

// 合计毛利率（D2加权合计+D3按站点+币种分组，剔除NEEDS_DATA）
function aggregateMargin(calcVersion) {
	return request.get('/amazon/api/v1/profit/v2/aggregate-margin', { params: { calcVersion } });
}

export default { query, recalculate, aggregateMargin };
