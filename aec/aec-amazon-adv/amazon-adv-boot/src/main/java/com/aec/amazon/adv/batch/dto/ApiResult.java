package com.aec.amazon.adv.batch.dto;

/** 单次Amazon API调用结果。 */
public class ApiResult {
    private boolean success;
    private boolean timeout;
    private String responseJson;
    private String requestJson;
    private String errorMsg;

    public static ApiResult ok(String req, String resp) {
        ApiResult r = new ApiResult();
        r.success = true; r.requestJson = req; r.responseJson = resp;
        return r;
    }
    public static ApiResult fail(String req, String resp, String msg) {
        ApiResult r = new ApiResult();
        r.success = false; r.requestJson = req; r.responseJson = resp; r.errorMsg = msg;
        return r;
    }
    public static ApiResult timeout(String req, String msg) {
        ApiResult r = new ApiResult();
        r.success = false; r.timeout = true; r.requestJson = req; r.errorMsg = msg;
        return r;
    }
    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }
    public boolean isTimeout() { return timeout; }
    public void setTimeout(boolean timeout) { this.timeout = timeout; }
    public String getResponseJson() { return responseJson; }
    public void setResponseJson(String responseJson) { this.responseJson = responseJson; }
    public String getRequestJson() { return requestJson; }
    public void setRequestJson(String requestJson) { this.requestJson = requestJson; }
    public String getErrorMsg() { return errorMsg; }
    public void setErrorMsg(String errorMsg) { this.errorMsg = errorMsg; }
}
