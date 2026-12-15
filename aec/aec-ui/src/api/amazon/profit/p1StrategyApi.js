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

// ===== 淡旺季权重：唯一事实源 product_seasonality_weights，补货引擎直接消费 =====
function queryWeights() {
	return request.get('/amazon/api/v1/strategy/weights');
}
function queryWeight(sku, marketplaceid) {
	return request.get('/amazon/api/v1/strategy/weight', { params: { sku, marketplaceid } });
}
function saveWeight(data) {
	return request.post('/amazon/api/v1/strategy/weight/save', data);
}
// 批量导入淡旺季权重：AI提案/Excel/JSON统一入口，逐行校验/幂等/写历史，MANUAL锁定行默认不覆盖
function batchImportWeights(rows, operator, skipLocked) {
	return request.post('/amazon/api/v1/strategy/weight/batch-import', rows, {
		params: { operator, skipLocked: skipLocked !== false }
	});
}
function queryWeightHistory(sku, marketplaceid, limit) {
	return request.get('/amazon/api/v1/strategy/weight/history', {
		params: { sku, marketplaceid, limit }
	});
}
// 触发 P3 补货重算：导入权重后让新权重进入补货计划（dryRun=false 实写）
function recalcReplenish(dryRun) {
	return request.post('/amazon/api/v1/replenish3/recalculate', null, { params: { dryRun: dryRun !== false } });
}
// 回滚权重到指定历史记录的旧值
function restoreWeight(historyId) {
	return request.post('/amazon/api/v1/strategy/weight/restore', null, { params: { historyId } });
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

export default {
	queryHealth, queryTags, recalculate, saveTag, batchImportTags, queryProfiles, saveProfile, productImages,
	queryWeights, queryWeight, saveWeight, batchImportWeights, queryWeightHistory, recalcReplenish, restoreWeight
};
