import request from "@/utils/request.js";

const BASE = "/amazon/api/v1/replenish";

/** 补货建议分页列表 */
function list(data) {
    return request.post(BASE + "/list", data);
}
/** 顶部统计卡片(与筛选条件一致) */
function summary(data) {
    return request.post(BASE + "/summary", data);
}
/** 补货详情(计算过程追溯) */
function detail(id) {
    return request.get(BASE + "/detail", { params: { id } });
}
/** 全量重算(手动触发；定时由服务端AEC-SYNC任务驱动) */
function calculate() {
    return request.post(BASE + "/calculate", {});
}
/** 规则列表 */
function rules() {
    return request.get(BASE + "/rules");
}
/** 保存规则(含版本留痕) */
function saveRule(data) {
    return request.post(BASE + "/rule/save", data);
}
/** 删除规则 */
function deleteRule(id) {
    return request.post(BASE + "/rule/delete", null, { params: { id } });
}
/** 规则历史版本 */
function ruleVersions(ruleId) {
    return request.get(BASE + "/rule/versions", { params: { ruleId } });
}
/** 加入补货计划(单个/批量) */
function planAdd(data) {
    return request.post(BASE + "/plan/add", data);
}
/** 调整计划明细 */
function planAdjust(data) {
    return request.post(BASE + "/plan/adjust", data);
}
/** 关联ERP采购单(运营在ERP建单后回写) */
function linkPurchase(planId, purchaseFormId) {
    return request.post(BASE + "/plan/linkPurchase", null, { params: { planId, purchaseFormId } });
}
/** 取消补货计划 */
function cancelPlan(planId) {
    return request.post(BASE + "/plan/cancel", null, { params: { planId } });
}
/** 补货计划列表 */
function planList(status) {
    return request.get(BASE + "/plan/list", { params: { status } });
}
/** 补货计划详情 */
function planDetail(id) {
    return request.get(BASE + "/plan/detail", { params: { id } });
}
/** 操作日志 */
function logs(bizType) {
    return request.get(BASE + "/logs", { params: { bizType } });
}
/** 补货全局配置(含淡旺季开关/强度) */
function loadConfig() {
    return request.get(BASE + "/config");
}
/** 保存淡旺季影响因子配置(全局开关+强度) */
function saveSeasonConfig(data) {
    return request.post(BASE + "/config/season", data);
}
/** P2：保存历史同期销量叠加层配置(开关/影响权重/窗口/季节来源) */
function saveHistoryConfig(data) {
    return request.post(BASE + "/config/history", data);
}
/** 加载日销量公式(复用现有产品优化接口) */
function loadSalesFormula() {
    return request.get("/amazon/api/v1/report/product/productInOpt/loadformula");
}
/** 保存日销量公式(复用现有产品优化接口，后端校验权重/表达式) */
function saveSalesFormula(formuladata) {
    return request.get("/amazon/api/v1/report/product/productInOpt/formulaSave", { params: { formuladata } });
}

export default {
    list, summary, detail, calculate,
    rules, saveRule, deleteRule, ruleVersions,
    planAdd, planAdjust, linkPurchase, cancelPlan, planList, planDetail, logs,
    loadConfig, saveSeasonConfig, saveHistoryConfig, loadSalesFormula, saveSalesFormula,
};
