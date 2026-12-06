import request from "@/utils/request.js";

/**
 * 产品分析（宽表）—— 对标赛狐。隔离新增接口，不改动 productAnysApi.js。
 */
function wideList(data) {
	return request.post("/amazon/api/v1/report/product/analysis/wideList", data);
}

export default {
	wideList,
};
