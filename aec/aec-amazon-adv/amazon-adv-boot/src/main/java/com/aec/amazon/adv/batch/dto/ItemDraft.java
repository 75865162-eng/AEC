package com.aec.amazon.adv.batch.dto;

/** 预览明细草稿：标准化行 + 匹配结果 + 校验结果，落库前的载体。 */
public class ItemDraft {
    private RawRow row;
    private MatchResult match;
    private ValidationResult validation;

    public ItemDraft() {}
    public ItemDraft(RawRow row, MatchResult match, ValidationResult validation) {
        this.row = row; this.match = match; this.validation = validation;
    }
    public RawRow getRow() { return row; }
    public void setRow(RawRow row) { this.row = row; }
    public MatchResult getMatch() { return match; }
    public void setMatch(MatchResult match) { this.match = match; }
    public ValidationResult getValidation() { return validation; }
    public void setValidation(ValidationResult validation) { this.validation = validation; }
}
