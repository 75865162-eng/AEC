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

// 人工标签选择：落库并锁定，防重算覆盖
function saveTag(data, operator) {
	return request.post('/amazon/api/v1/strategy/tag/save', data, { params: { operator } });
}

// 批量导入经营标签：逐行校验/幂等/锁定，返回逐行明细
function batchImportTags(rows, operator) {
	return request.post('/amazon/api/v1/strategy/tag/batch-import', rows, { params: { operator } });
}

// 经营主档：经营目标/负责人/最低利润/截止日（C/F维来源）
function queryProfiles(params) {
	return request.get('/amazon/api/v1/strategy/profiles', { params });
}
function saveProfile(data) {
	return request.post('/amazon/api/v1/strategy/profile/save', data);
}

// 全站复用：按 SKU 批量取产品图片可访问 URL（SKU 左侧图片默认规则）
function productImages(skus) {
	// 后端 @RequestParam List<String> skus 只接受重复 skus= 参数；
	// axios 默认把数组序列化为 skus[]= 会导致 400，故显式用 paramsSerializer。
	return request.get('/amazon/api/v1/strategy/product-images', {
		// ignoreRepeat: 该端点会被批量拆成多批并发请求，URL 相同；request 拦截器默认按
		//   config.url 去重会 cancel 掉同 URL 的其它批次，导致图片请求互相取消、整列占位图。
		//   paramsSerializer 只拼 skus，不会把 ignoreRepeat 写进 URL；此标记仅用于绕过去重。
		params: { skus, ignoreRepeat: true },
		paramsSerializer: params => {
			const list = params.skus || [];
			return list.map(s => 'skus=' + encodeURIComponent(s)).join('&');
		}
	});
}

export default { queryHealth, queryTags, recalculate, saveTag, batchImportTags, queryProfiles, saveProfile, productImages };
