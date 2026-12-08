package com.aec.amazon.adv.batch.dto;

/** 业务校验结果。 */
public class ValidationResult {
    private boolean valid;
    private String status;      // VALID/INVALID
    private String errorType;   // INVALID_FIELD/INVALID_VALUE/DUP_KEYWORD等
    private String msg;
    private String targetField;
    private String targetValue;

    public static ValidationResult ok() {
        ValidationResult r = new ValidationResult();
        r.valid = true; r.status = BatchConstants.VALID;
        return r;
    }
    public static ValidationResult fail(String errorType, String msg) {
        ValidationResult r = new ValidationResult();
        r.valid = false; r.status = BatchConstants.INVALID;
        r.errorType = errorType; r.msg = msg;
        return r;
    }
    public boolean isValid() { return valid; }
    public void setValid(boolean valid) { this.valid = valid; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getErrorType() { return errorType; }
    public void setErrorType(String errorType) { this.errorType = errorType; }
    public String getMsg() { return msg; }
    public void setMsg(String msg) { this.msg = msg; }
    public String getTargetField() { return targetField; }
    public void setTargetField(String targetField) { this.targetField = targetField; }
    public String getTargetValue() { return targetValue; }
    public void setTargetValue(String targetValue) { this.targetValue = targetValue; }
}
