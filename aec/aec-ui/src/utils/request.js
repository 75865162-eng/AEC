import axios from 'axios'
import router from "@/router";
import store from '@/store/index';
import { ElNotification, ElMessageBox, ElMessage, ElLoading } from 'element-plus'
import { getToken } from '@/utils/auth'
import errorCode from '@/utils/errorCode'
import { tansParams, blobValidate } from '@/utils/aec'
import { saveAs } from 'file-saver'

// 懒加载 useUserStore，打破 request.js ↔ useUserStore.js 循环引用
let _useUserStore = null;
async function getUseUserStore() {
	if (!_useUserStore) {
		const mod = await import('@/hooks/store/useUserStore.js');
		_useUserStore = mod.default;
	}
	return _useUserStore;
}

let downloadLoadingInstance
const CancelToken = axios.CancelToken;
let cancelMap = new Map();
// 取消键按「方法 + URL」区分：同一 URL 的 GET/POST（如 /ai/api/v1/mcp 读注册信息与 JSON-RPC）可并行，不被误取消
const cancelKey = (config) => String(config?.method || 'get').toUpperCase() + ' ' + (config?.url || '');

// ===== 全站搜索关键词归一化：不分大小写、不分空格 =====
// 仅处理"纯搜索用途"的参数名，避免误伤保存/编辑实体时同名字段。
// 编码/关键词类：去所有空白 + 转大写（SKU/ASIN/关键词本身无空格，配合后端可命中带空格输入）。
const SEARCH_PARAM_KEYS_FULL = new Set([
	'search', 'keywords', 'keyword', 'searchKey', 'searchText', 'searchValue', 'queryText', 'query'
]);
// 名称类：仅去首尾空格 + 转大写（名称本身可能含空格，去内部空格会破坏 DB 中带空格的值）。
const SEARCH_PARAM_KEYS_TRIM = new Set([
	'campaignName', 'adGroupsName', 'adGroupName'
]);
const normalizeSearchParams = (obj) => {
	if (!obj || typeof obj !== 'object' || Array.isArray(obj)
		|| obj instanceof FormData || obj instanceof URLSearchParams || obj instanceof Blob) {
		return obj;
	}
	let copy = null;
	for (const key of Object.keys(obj)) {
		if (typeof obj[key] !== 'string') continue;
		let normalized = null;
		if (SEARCH_PARAM_KEYS_FULL.has(key)) {
			normalized = obj[key].replace(/\s+/g, '').toUpperCase();
		} else if (SEARCH_PARAM_KEYS_TRIM.has(key)) {
			normalized = obj[key].trim().toUpperCase();
		}
		if (normalized !== null && normalized !== obj[key]) {
			if (!copy) copy = { ...obj };
			copy[key] = normalized;
		}
	}
	return copy === null ? obj : copy;
};

// 处理大数字精度问题（将超过安全整数范围的数字转为字符串）
const jsonParseWithBigInt = (data) => {
	if (typeof data !== 'string') {
		return data;
	}
	// 空字符串直接返回空对象，避免 JSON.parse("") 抛出 SyntaxError
	if (data.trim() === '') {
		return {};
	}
	try {
		return JSON.parse(data, (key, value) => {
			if (typeof value === 'number' && value > Number.MAX_SAFE_INTEGER) {
				return value.toString()
			}
			return value
		})
	} catch (e) {
		// JSON 解析失败时返回原始数据
		return data;
	}
}

const request = axios.create({
	timeout: 600000,
	headers: { 'Content-Type': 'application/json;charset=utf-8' },
	transformResponse: [jsonParseWithBigInt]
})
request.defaults.maxConcurrentRequests = 100;
axios.defaults.timeout = 300000;
// 请求白名单，如果请求在白名单里面，将不会被拦截校验权限
const whiteUrls = [
	"/user/add",
	'/user/getUserList',
	'/admin/api/v1/auth/login',
	'/admin/api/v1/auth/ssologinisrun',
	"/user/update",
	"/user/deleteUser",
	"/admin/api/v1/sms/checkSmsCode",
	"/amazon/api/v1/amzauthority/authSeller",
	"/amazonadv/api/v1/advert/bindAdvAuthData",
	"/admin/api/v1/users/getSmsCode",
	"/admin/api/v1/users/getEmailCode",
	"/admin/api/v1/users/register",
	"/admin/api/v1/auth/mfacode",
	"/admin/api/v1/users/updatePasswordForget",
	"/admin/api/v1/auth/verifySmsCode",
	"/quote/api/v1/quote/supplier/submitPrice/**",
	"/quote/api/v1/quote/supplier/submitPrice",
	"/quote/api/v1/quote/supplier/listSupplierOrder",
]
const whiteMutiUrls = [
	"/api/finance/periods/groups",
	"/admin/api/feishu/table/typeList",
	"/amazon/api/v0/feed/submitfeedInfo",
	"/amazon/api/v1/shipInboundPlan/getShipRecordByMarket",
	"/amazon/api/v1/report/product/analysis/productdetailByInfo",
	"/amazon/api/v1/shipForm/guidance",
	"/amazon/api/v1/product/salesplan/getExpandCountryData",
	"/amazon/api/v1/amzauthority/getAmazonGroup",
	"/amazon/api/v1/amzauthority/getMarketByGroup",
	"/erp/api/v1/material/getMaterialInventoryInfo",
	"/erp/api/v1/purchase/plan/getLast",
	"/erp/api/v1/warehouse/getlist",
	"/erp/api/v1/assembly/getSubForm",
	"/erp/api/v1/purchase_form/getPriceBySupplier",
	"/erp/api/v1/warehouse/shelf/list",
	"/erp/api/v1/warehouse/shelfInventoryOptPro/list",
	"/erp/api/v1/shipTransCompany/getTranlist",
	"/erp/api/v1/shipTransCompany/getChannel",
	"/erp/api/v1/shipTransCompany/getCompanyTranstypeList",
	"/admin/api/v1/dict-items",
	"/admin/api/v1/sysprogress",
	"/amazonadv/api/v1/advert/loadProfile",
	"/amazonadv/api/v1/advCampaignManager/getCampaignPlacement",
	"/amazonadv/api/v1/advAdgroupManager/getAdGroupSuggestBid",
	"/amazonadv/api/v1/advKeywordManager/getKeywordSuggestBid",
	"/amazonadv/api/v1/advProductAdsManager/getProductAdotherAsin",
	"/amazonadv/api/v1/advProductTargeManager/getTargetBidRecommendations",
	"/amazonadv/api/v1/advProductTargeManager/getRecommendationsProductCount",
	"/amazonadv/api/v1/advProductTargeManager/getNagetiveTargetforQuery",
	 "/amazon/api/v2/ship/customsxml/customsData",
	"/erp/api/v1/purchase/plan/item/listHis",
	"/erp/api/v1/purchase_form/getReceiveReport",
	"/amazon/api/v2/shipInboundPlan/shipment/getBaseInfo",
	"/amazon/api/v2/shipInboundPlan/transportation/listTransportationOptions",
	"/erp/api/v1/purchase_form/recallEntry",
	"/admin/api/v1/users/info",
]

/**
 * 通配符路径匹配
 * 支持 /** 前缀匹配，匹配所有子路径
 * 支持 * 通配符，匹配任意字符（不包含路径分隔符/）
 */
const matchUrl = (url, pattern) => {
    // 精确匹配
    if (url === pattern) {
        return true;
    }
    
    // 前缀匹配：以 /** 结尾，匹配所有子路径
    if (pattern.endsWith('/**')) {
        const prefix = pattern.slice(0, -3);
        // 如果前缀为空或者url以prefix开头，匹配成功
        if (!prefix || url.startsWith(prefix)) {
            return true;
        }
        return false;
    }
    
    // 通配符匹配
    if (pattern.includes('*')) {
        // 将通配符模式转换为正则表达式
        let regexStr = pattern
            .replace(/[.*+?^${}()|[\]\\]/g, '\\$&')  // 转义特殊字符
            .replace(/\\*\\*/g, '.*')                 // ** 匹配任意路径
            .replace(/\\*/g, '[^/]*')                // * 匹配单层路径
        const regex = new RegExp(`^${regexStr}$`);
        return regex.test(url);
    }
    
    return false;
};

/**
 * 检查URL是否在白名单中，支持通配符匹配
 */
const isWhiteUrl = (url) => {
    for (const pattern of whiteUrls) {
        if (matchUrl(url, pattern)) {
            return true;
        }
    }
    return false;
};

/**
 * 检查URL是否在重复请求白名单中，支持通配符匹配
 */
const isWhiteMutiUrl = (url) => {
    for (const pattern of whiteMutiUrls) {
        if (matchUrl(url, pattern)) {
            return true;
        }
    }
    return false;
};

// request 拦截器
// 可以自请求发送前对请求做一些处理
// 比如统一加token，对请求参数统一加密 

request.interceptors.request.use(async config => {
	// 调试日志：查看发票查询请求的参数
	if (config.url && config.url.includes('invoice/list')) {
		console.log('发票查询请求URL:', config.url)
		console.log('发票查询请求参数:', config.params)
	}
	// 取出sessionStorage里面缓存的用户信息
	let jsessionid = localStorage.getItem("jsessionid");
	if (!isWhiteUrl(config.url) ) {  // 校验请求白名单
		if (!jsessionid) {
			localStorage.getItem("jsessionid")
			if (!sessionStorage.getItem("old_url_before_login")) {
				sessionStorage.setItem("old_url_before_login", window.location.pathname + window.location.search);
			}
			router.push("/ssologin");
		} else {
			var storage_jsessiontime = localStorage.getItem("jsessiontime");
			if (storage_jsessiontime) {
				let jsessiontime = store.state.jessionStore.jsessiontime;
				if (jsessiontime && jsessiontime != "null" && jsessiontime != null && jsessiontime != undefined) {
					if (storage_jsessiontime != jsessiontime) {
						ElMessage.error("账户异常，请刷新浏览器");
						return null;
					}
				} else {
					store.dispatch("jessionStore/setJessionTime", storage_jsessiontime);
				}
			} else {
				localStorage.setItem("jsessiontime", new Date().getTime());
				storage_jsessiontime = localStorage.getItem("jsessiontime");
				store.dispatch("jessionStore/setJessionTime", storage_jsessiontime);
			}
			config.headers['jsessionid'] = jsessionid;  // 设置请求头

			// 登出等关键接口跳过套餐限制检查
			const skipLimitUrls = ['/admin/api/v1/auth/apilogout', '/admin/api/v1/users/findbindlist'];
			const shouldSkipLimit = skipLimitUrls.some(url => config.url.indexOf(url) >= 0);

			// 检查用户套餐是否到期、订单使用量是否超过限制
			// 同步快速检查：如果已确认超限，直接阻断请求
			const useUserStore = await getUseUserStore();
			if (!shouldSkipLimit && useUserStore.isPackageLimitExceeded()) {
				throw new axios.Cancel('套餐额度已用完，请求被阻断');
			}
			// 跳过检查过程中的内部 API 调用，避免死循环
			if (!shouldSkipLimit && !useUserStore.isCurrentlyCheckingPackageLimit()) {
				const status = await useUserStore.throttledCheckPackageLimit();
				if (status === 'exceeded') {
					throw new axios.Cancel('套餐额度已用完，请求被阻断');
				}
			}
		}
	}
	const reqKey = cancelKey(config);
	if (cancelMap.has(reqKey)) {
		let isIgnoreReportUrl = config.url.indexOf("ignoreRepeat") >= 0 || (config.params && config.params.ignoreRepeat);
		if (!isWhiteMutiUrl(config.url) && !isIgnoreReportUrl) {
			cancelMap.get(reqKey)();// 取消请求
		}
		cancelMap.delete(reqKey); // 仓库里删除链接
	}
	// 统一在请求前添加 cancelToken 方法
	config.cancelToken = new CancelToken(function executor(c) {
		// executor 函数接收一个 cancel 函数作为参数
		cancelMap.set(reqKey, c)
	})

	// 全站搜索关键词归一化：GET params 与 POST body 均处理，实现不分大小写、不分空格
	config.params = normalizeSearchParams(config.params);
	config.data = normalizeSearchParams(config.data);

	return config
}, error => {
	return Promise.reject(error)
});

// response 拦截器
// 可以在接口响应后统一处理结果
request.interceptors.response.use(
	response => {
		let res = response.data;
		// 如果是返回的文件
		if (response.config && cancelMap.has(cancelKey(response.config))) {
			cancelMap.delete(cancelKey(response.config));
		}

		if (response.config.responseType === 'blob') {
			return res
		}
		// AEC AI 模块返回裸 JSON（无 code 包装，如 chat 的 answer / skills 数组），直接放行，
		// 避免被下方 code==200 校验误判为业务失败并 reject（导致前端显示 [object Object]）。
		if (response.config.url && response.config.url.indexOf('/ai/api/') >= 0) {
			return res
		}
		// 兼容服务端返回的字符串数据
		if (typeof res === 'string') {
			if (res == "noauth") {
				localStorage.removeItem("jsessionid");
				if (!sessionStorage.getItem("old_url_before_login")) {
					sessionStorage.setItem("old_url_before_login", window.location.pathname + window.location.search);
				}
				router.push("/ssologin");
			}
			res = res ? JSON.parse(res) : res
		}
		// 验证token
		if (res && res.data) {
			if (res.code === 401) {
				localStorage.removeItem("jsessionid");
				if (!sessionStorage.getItem("old_url_before_login")) {
					sessionStorage.setItem("old_url_before_login", window.location.pathname + window.location.search);
				}
				router.push("/ssologin");
			}
		}
		if (res.code == 200 || res.code == 0) {
			return res;
		} else {
			if (res && res.msg) {
				ElMessage.error(res.msg);
			}
			return Promise.reject(res);
		}
	},
	error => {
		if (error.config && cancelMap.has(cancelKey(error.config))) {
			cancelMap.delete(cancelKey(error.config));
		}

		// 有 HTTP 响应时，优先按状态码处理（不依赖 response.data 是否为空）
		if (error.response) {
			// 401/403：认证失败，清除 token 跳转登录
			if (error.response.status === 401 || error.response.status === 403) {
				localStorage.removeItem("jsessionid");
				if (!sessionStorage.getItem("old_url_before_login")) {
					sessionStorage.setItem("old_url_before_login", window.location.pathname + window.location.search);
				}
				router.push("/ssologin");
				return Promise.reject(error);
			}

			// 502/503/504：服务不可用
			if (error.response.status === 502 || error.response.status === 503 || error.response.status === 504) {
				ElMessage.error('服务不可用，请检查后端服务是否启动');
				return Promise.reject(error);
			}

			// Blob 响应（如导出失败）
			if (error.response.data instanceof Blob) {
				var reader = new FileReader();
				reader.readAsText(error.response.data, 'utf-8');
				reader.onload = function (e) {
					var result = JSON.parse(reader.result);
					ElMessage.error('导出失败！');
				}
				return Promise.reject(error);
			}

			// 有响应数据时，处理业务错误消息
			if (error.response.data) {
				if (error.response.data.code === 401) {
					localStorage.removeItem("jsessionid");
					if (!sessionStorage.getItem("old_url_before_login")) {
						sessionStorage.setItem("old_url_before_login", window.location.pathname + window.location.search);
					}
					router.push("/ssologin");
				} else if (error.response.data.msg) {
					if (error.response.data.msg.indexOf("Duplicate entry") >= 0) {
						ElMessage.error("数据重复冲突，请勿频繁保存，如功能无法使用请联系管理员");
					} else if (error.response.data.msg.indexOf("milliseconds ago") >= 0) {
						ElMessage.error("查询数据超时，请缩小查询范围或稍后重试");
					} else {
						ElMessage({
							dangerouslyUseHTMLString: true,
							message: error.response.data.msg,
							type: "error"
						})
					}
				}
			}
			return Promise.reject(error);
		}

		// 没有响应（网络错误、超时、请求被取消等）
		if (!axios.isCancel(error)) {
			ElMessage.error('网络请求失败，请检查网络连接或服务是否启动');
		}
		return Promise.reject(error);
	}
)

// 通用下载方法
export function download(url, params, filename, config) {
	downloadLoadingInstance = ElLoading.service({ text: "正在下载数据，请稍候", background: "rgba(0, 0, 0, 0.7)", })
	return request.post(url, params, {
		transformRequest: [(params) => { return tansParams(params) }],
		headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
		responseType: 'blob',
		...config
	}).then(async (data) => {
		const isBlob = blobValidate(data)
		if (isBlob) {
			const blob = new Blob([data])
			saveAs(blob, filename)
		} else {
			const resText = await data.text()
			const rspObj = JSON.parse(resText)
			const errMsg = errorCode[rspObj.code] || rspObj.msg || errorCode['default']
			ElMessage.error(errMsg)
		}
		downloadLoadingInstance.close()
	}).catch((r) => {
		console.error(r)
		ElMessage.error('下载文件出现错误，请联系管理员！')
		downloadLoadingInstance.close()
	})
}

export default request