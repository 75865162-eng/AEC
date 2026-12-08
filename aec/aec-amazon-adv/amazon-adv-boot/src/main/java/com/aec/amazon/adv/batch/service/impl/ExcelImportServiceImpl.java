package com.aec.amazon.adv.batch.service.impl;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dao.AdvBatchSheetMapper;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.pojo.AdvBatchFile;
import com.aec.amazon.adv.batch.pojo.AdvBatchSheet;
import com.aec.amazon.adv.batch.service.IExcelImportService;
import com.aec.amazon.adv.batch.service.impl.BatchFileServiceImpl;
import com.aec.amazon.adv.common.pojo.BaseException;
import com.alibaba.fastjson.JSON;

import jakarta.annotation.Resource;

/**
 * Excel/CSV 解析：多Sheet、中英文表头、保留原始行号、公式注入防护。
 */
@Service
public class ExcelImportServiceImpl implements IExcelImportService {

    @Resource
    private AdvBatchSheetMapper sheetMapper;

    /** 公式注入前缀：这些字符开头的值在写入Excel导出时需转义（此处先标记） */
    private static final char[] FORMULA_TRIGGERS = {'=', '+', '-', '@'};

    @Override
    public Map<String, String> detectHeaders(AdvBatchFile file) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        String ext = BatchFileServiceImpl.extOf(file.getFileName());
        if ("csv".equals(ext)) {
            List<String> first = readCsvRows(file.getContent(), file.getFileName(), 1);
            if (!first.isEmpty()) {
                String[] cols = splitCsv(first.get(0));
                for (int i = 0; i < cols.length; i++) {
                    headers.put("col" + i, sanitize(cols[i]));
                }
            }
        } else {
            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(file.getContent()))) {
                Sheet sheet = wb.getSheetAt(0);
                Row head = findHeaderRow(sheet);
                if (head != null) {
                    for (Cell c : head) {
                        headers.put("col" + c.getColumnIndex(), sanitize(cellText(c)));
                    }
                }
            } catch (Exception e) {
                throw new BaseException("表头识别失败：" + e.getMessage());
            }
        }
        return headers;
    }

    @Override
    public List<RawRow> parseFile(AdvBatchFile file, Map<String, String> headerMap) {
        List<RawRow> rows = new ArrayList<RawRow>();
        String ext = BatchFileServiceImpl.extOf(file.getFileName());
        if ("csv".equals(ext)) {
            rows.addAll(parseCsv(file, headerMap));
        } else {
            rows.addAll(parseExcel(file, headerMap));
        }
        return rows;
    }

    private List<RawRow> parseExcel(AdvBatchFile file, Map<String, String> headerMap) {
        List<RawRow> out = new ArrayList<RawRow>();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(file.getContent()))) {
            for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                Sheet sheet = wb.getSheetAt(s);
                String sheetName = sheet.getSheetName();
                Row head = findHeaderRow(sheet);
                if (head == null) continue;
                int headIdx = head.getRowNum();
                // 列索引 -> 标准字段
                Map<Integer, String> colStd = new HashMap<Integer, String>();
                for (Cell c : head) {
                    String rawHeader = sanitize(cellText(c));
                    String key = "col" + c.getColumnIndex();
                    String std = headerMap.get(key);
                    if (std == null) std = headerMap.get(rawHeader);
                    if (std != null) colStd.put(c.getColumnIndex(), std);
                }
                int dataRows = 0;
                for (int r = headIdx + 1; r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null || isEmptyRow(row)) continue;
                    RawRow rr = new RawRow();
                    rr.setFileId(file.getId() == null ? null : file.getId().longValue());
                    rr.setSheetId(null);
                    rr.setFileName(file.getFileName());
                    rr.setSheetName(sheetName);
                    rr.setRowNo(r + 1); // Excel行号从1开始
                    for (Map.Entry<Integer, String> e : colStd.entrySet()) {
                        Cell cell = row.getCell(e.getKey());
                        String value = sanitize(cellText(cell));
                        rr.put(e.getValue(), value);
                    }
                    out.add(rr);
                    dataRows++;
                }
                persistSheet(file, sheetName, dataRows, headerMap);
            }
        } catch (BaseException e) {
            throw e;
        } catch (Exception e) {
            throw new BaseException("Excel解析失败：" + e.getMessage());
        }
        return out;
    }

    private List<RawRow> parseCsv(AdvBatchFile file, Map<String, String> headerMap) {
        List<RawRow> out = new ArrayList<RawRow>();
        List<String> lines = readCsvRows(file.getContent(), file.getFileName(), 0);
        if (lines.isEmpty()) return out;
        String[] head = splitCsv(lines.get(0));
        Map<Integer, String> colStd = new HashMap<Integer, String>();
        for (int i = 0; i < head.length; i++) {
            String rawHeader = sanitize(head[i]);
            String std = headerMap.get("col" + i);
            if (std == null) std = headerMap.get(rawHeader);
            if (std != null) colStd.put(i, std);
        }
        for (int r = 1; r < lines.size(); r++) {
            String[] cols = splitCsv(lines.get(r));
            if (cols.length == 0 || allBlank(cols)) continue;
            RawRow rr = new RawRow();
            rr.setFileId(file.getId() == null ? null : file.getId().longValue());
            rr.setFileName(file.getFileName());
            rr.setSheetName("CSV");
            rr.setRowNo(r + 1);
            for (Map.Entry<Integer, String> e : colStd.entrySet()) {
                if (e.getKey() < cols.length) {
                    rr.put(e.getValue(), sanitize(cols[e.getKey()]));
                }
            }
            out.add(rr);
        }
        persistSheet(file, "CSV", out.size(), headerMap);
        return out;
    }

    private void persistSheet(AdvBatchFile file, String sheetName, int rowCount, Map<String, String> headerMap) {
        try {
            AdvBatchSheet sh = new AdvBatchSheet();
            sh.setTaskId(file.getTaskId());
            sh.setFileId(file.getId());
            sh.setSheetName(sheetName);
            sh.setRowCount(rowCount);
            sh.setHeaderMap(JSON.toJSONString(headerMap));
            sh.setCreateTime(new java.util.Date());
            sheetMapper.insertSelective(sh);
        } catch (Exception ignored) {
            // sheet统计落库失败不影响解析
        }
    }

    /** 查找表头行：前10行中含最多已知关键字的行 */
    private Row findHeaderRow(Sheet sheet) {
        Row best = null;
        int bestScore = 0;
        int limit = Math.min(sheet.getLastRowNum(), 10);
        for (int r = 0; r <= limit; r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            int score = 0;
            for (Cell c : row) {
                String t = sanitize(cellText(c)).toLowerCase();
                if (t.contains("campaign") || t.contains("活动") || t.contains("keyword")
                        || t.contains("关键词") || t.contains("state") || t.contains("状态")
                        || t.contains("bid") || t.contains("竞价") || t.contains("adgroup")
                        || t.contains("广告组") || t.contains("budget") || t.contains("预算")) {
                    score++;
                }
            }
            if (score > bestScore) { bestScore = score; best = row; }
        }
        return bestScore > 0 ? best : sheet.getRow(0);
    }

    /** 读取CSV行（UTF-8，兼容BOM） */
    private List<String> readCsvRows(byte[] content, String fileName, int skip) {
        List<String> lines = new ArrayList<String>();
        Charset cs = Charset.forName("UTF-8");
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(content), cs))) {
            String line;
            int i = 0;
            while ((line = br.readLine()) != null) {
                if (i == 0) line = stripBom(line);
                if (i >= skip) lines.add(line);
                i++;
            }
        } catch (Exception e) {
            throw new BaseException("CSV解析失败：" + e.getMessage());
        }
        return lines;
    }

    /** 简易CSV分隔（支持引号包裹） */
    private String[] splitCsv(String line) {
        List<String> cols = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"'); i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == ',' && !quoted) {
                cols.add(sb.toString()); sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        cols.add(sb.toString());
        return cols.toArray(new String[0]);
    }

    private String stripBom(String s) {
        if (s != null && !s.isEmpty() && s.charAt(0) == '\uFEFF') return s.substring(1);
        return s;
    }

    private boolean isEmptyRow(Row row) {
        for (Cell c : row) {
            if (c != null && !sanitize(cellText(c)).isEmpty()) return false;
        }
        return true;
    }

    private boolean allBlank(String[] arr) {
        for (String s : arr) if (s != null && !s.trim().isEmpty()) return false;
        return true;
    }

    /** 单元格文本（兼容字符串/数字/布尔/公式） */
    private String cellText(Cell cell) {
        if (cell == null) return null;
        int type = cell.getCellType();
        if (Cell.CELL_TYPE_NUMERIC == type) {
            BigDecimal v = BigDecimal.valueOf(cell.getNumericCellValue());
            return v.stripTrailingZeros().toPlainString();
        }
        if (Cell.CELL_TYPE_BOOLEAN == type) {
            return String.valueOf(cell.getBooleanCellValue());
        }
        if (Cell.CELL_TYPE_FORMULA == type) {
            try {
                return cell.getStringCellValue();
            } catch (Exception ignored) {
                return String.valueOf(cell.getNumericCellValue());
            }
        }
        return cell.getStringCellValue();
    }

    /** 清洗值：去首尾空格 + 公式注入字符前加单引号防护 */
    private String sanitize(String s) {
        if (s == null) return "";
        String v = s.trim();
        if (!v.isEmpty()) {
            char first = v.charAt(0);
            for (char t : FORMULA_TRIGGERS) {
                if (first == t) { v = "'" + v; break; }
            }
        }
        return v;
    }
}
