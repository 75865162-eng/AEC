import request from "@/utils/request.js";

/**
 * 产品分析（宽表）—— 对标赛狐。隔离新增接口，不改动 productAnysApi.js。
 */
function wideList(data) {
	return request.post("/amazon/api/v1/report/product/analysis/wideList", data);
}

/** 手册口径（2026-12-18）：店铺级 G3 汇总（月租/服务费/未归因广告费等） */
function profitShop(params) {
	return request.get("/amazon/api/v1/profit/fact/shop", { params });
}

/** 手册口径：对账 12 条结果 */
function profitRecon(params) {
	return request.get("/amazon/api/v1/profit/fact/recon", { params });
}

/** 时间段+对比：按日期区间真实聚合销售类指标并计算对比值 */
function wideListByPeriod(data) {
	return request.post("/amazon/api/v1/report/product/analysis/wideListByPeriod", data);
}

export default {
	wideList,
	wideListByPeriod,
	profitShop,
	profitRecon,
};
