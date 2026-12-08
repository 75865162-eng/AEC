package com.aec.amazon.adv.batch.dto;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/** 标准化后的单行：表头已归一化到标准字段，保留来源文件/Sheet/行号。 */
public class RawRow {
    private Long fileId;
    private Long sheetId;
    private String fileName;
    private String sheetName;
    private int rowNo;
    private final Map<String, String> fields = new HashMap<String, String>();

    public Long getFileId() { return fileId; }
    public void setFileId(Long fileId) { this.fileId = fileId; }
    public Long getSheetId() { return sheetId; }
    public void setSheetId(Long sheetId) { this.sheetId = sheetId; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getSheetName() { return sheetName; }
    public void setSheetName(String sheetName) { this.sheetName = sheetName; }
    public int getRowNo() { return rowNo; }
    public void setRowNo(int rowNo) { this.rowNo = rowNo; }

    public void put(String stdField, String value) { fields.put(stdField, value); }
    public String get(String stdField) { return fields.get(stdField); }
    public boolean has(String stdField) {
        String v = fields.get(stdField);
        return v != null && !v.trim().isEmpty();
    }
    public Map<String, String> fields() { return fields; }

    /** 读取为 BigDecimal，非法返回 null */
    public BigDecimal decimal(String stdField) {
        String v = get(stdField);
        if (v == null || v.trim().isEmpty()) return null;
        try { return new BigDecimal(v.trim()); }
        catch (NumberFormatException e) { return null; }
    }
}
