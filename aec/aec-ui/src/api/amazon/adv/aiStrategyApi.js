import request from "@/utils/request";

// P2 AI 广告策略决策（只产出草稿，不写亚马逊）

function decide(data) {
	return request.post('/amazonadv/api/v1/strategy/decide', data);
}

function decideBatch(data) {
	return request.post('/amazonadv/api/v1/strategy/decide/batch', data);
}

function decideFromFunnel(params) {
	return request.get('/amazonadv/api/v1/strategy/decide/funnel', { params });
}

export default { decide, decideBatch, decideFromFunnel };
