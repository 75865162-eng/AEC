import request from "@/utils/request.js";

function getMyTableConfig(data) {
	return request.get('/admin/api/v1/sysUserTableConfig/get', { params: data });
}

function saveMyTableConfig(data) {
	return request.post('/admin/api/v1/sysUserTableConfig/save', data);
}

export default {
	getMyTableConfig,
	saveMyTableConfig,
};
