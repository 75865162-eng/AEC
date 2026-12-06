import request from "@/utils/request.js";

/**
 * 产品分析（宽表）—— 对标赛狐。隔离新增接口，不改动 productAnysApi.js。
 */
function wideList(data) {
	return request.post("/amazon/api/v1/report/product/analysis/wideList", data);
}

/** 时间段+对比：按日期区间真实聚合销售类指标并计算对比值 */
function wideListByPeriod(data) {
	return request.post("/amazon/api/v1/report/product/analysis/wideListByPeriod", data);
}

export default {
	wideList,
	wideListByPeriod,
};
