package com.aec.amazon.adv.controller;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.aec.amazon.adv.batch.pojo.AdvBatchFieldMapping;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
import com.aec.amazon.adv.batch.pojo.AdvBatchTask;
import com.aec.amazon.adv.batch.service.IBatchTaskService;
import com.aec.amazon.adv.batch.service.IFieldMappingService;
import com.aec.common.result.Result;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;

import jakarta.annotation.Resource;

/**
 * 广告批量调整中心 API（第一期SP）。
 * 路由前缀 /api/v1/advBatchCenter，网关加 /amazonadv。
 * 前端不直连Amazon API，写入均经 confirm()→执行引擎→AmazonAdsApiAdapter。
 */
@RestController
@RequestMapping("/api/v1/advBatchCenter")
public class AdvBatchCenterController {

    @Resource private IBatchTaskService taskService;
    @Resource private IFieldMappingService fieldMappingService;

    private String currentUser() {
        UserInfo u = UserInfoContext.get();
        return u == null ? null : u.getId();
    }

    /** 创建任务：上传文件(multipart) → 解析 → 匹配 → 校验 → 预览 */
    @PostMapping(value = "/create", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<AdvBatchTask> create(
            @RequestParam(value = "taskName", required = false) String taskName,
            @RequestParam(value = "profileid", required = false) String profileid,
            @RequestParam(value = "marketplace", required = false) String marketplace,
            @RequestParam(value = "campaignType", required = false, defaultValue = "sp") String campaignType,
            @RequestParam(value = "mappingId", required = false) Long mappingId,
            @RequestParam("files") MultipartFile[] files) {
        return Result.success(taskService.createTask(taskName, profileid, marketplace, campaignType, mappingId, files, currentUser()));
    }

    @GetMapping("/list")
    public Result<List<AdvBatchTask>> list(@RequestParam(required = false) String taskStatus) {
        java.util.Map<String, Object> f = new java.util.HashMap<String, Object>();
        if (taskStatus != null) f.put("taskStatus", taskStatus);
        return Result.success(taskService.listTasks(f));
    }

    @GetMapping("/{taskId}")
    public Result<AdvBatchTask> get(@PathVariable BigInteger taskId) {
        return Result.success(taskService.getTask(taskId));
    }

    /** 修改预览：支持账户/活动/修改类型/文件/异常类型筛选 */
    @GetMapping("/{taskId}/preview")
    public Result<List<AdvBatchItem>> preview(
            @PathVariable BigInteger taskId,
            @RequestParam(required = false) String profileid,
            @RequestParam(required = false) String campaignName,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String fileName,
            @RequestParam(required = false) String errorType,
            @RequestParam(required = false) String validStatus) {
        Map<String, Object> f = new java.util.HashMap<String, Object>();
        f.put("profileid", profileid); f.put("campaignName", campaignName);
        f.put("entityType", entityType); f.put("fileName", fileName);
        f.put("errorType", errorType); f.put("validStatus", validStatus);
        return Result.success(taskService.getTask(taskId) == null
                ? new java.util.ArrayList<AdvBatchItem>()
                : taskService.previewItems(taskId, f));
    }

    /** 勾选/排除（异常行服务端强制不可勾选） */
    @PostMapping("/{taskId}/select")
    public Result<String> select(@PathVariable BigInteger taskId,
                                 @RequestBody List<Map<String, Object>> selections) {
        taskService.updateSelection(taskId, selections);
        return Result.success("OK");
    }

    /** 修改目标值后重新校验 */
    @PostMapping("/{taskId}/revalidate/{itemId}")
    public Result<AdvBatchItem> revalidate(@PathVariable BigInteger taskId,
                                           @PathVariable BigInteger itemId,
                                           @RequestParam String targetField,
                                           @RequestParam String targetValue) {
        taskService.revalidateItem(itemId, targetField, targetValue);
        return Result.success(taskService.getItem(itemId));
    }

    /** 人工确认执行（服务端强校验执行权限） */
    @PostMapping("/{taskId}/confirm")
    public Result<Map<String, Object>> confirm(@PathVariable BigInteger taskId) {
        return Result.success(taskService.confirm(taskId, currentUser()));
    }

    @PostMapping("/{taskId}/cancel")
    public Result<String> cancel(@PathVariable BigInteger taskId) {
        taskService.cancel(taskId, currentUser());
        return Result.success("OK");
    }

    /** 重新执行失败项（重置后由用户再次确认） */
    @PostMapping("/{taskId}/retry")
    public Result<Map<String, Object>> retry(@PathVariable BigInteger taskId) {
        return Result.success(taskService.retryFailed(taskId, currentUser()));
    }

    /** 执行报告 */
    @GetMapping("/{taskId}/report")
    public Result<Map<String, Object>> report(@PathVariable BigInteger taskId) {
        return Result.success(taskService.report(taskId));
    }

    /** 导出报告：type=all/success/failed/pending */
    @GetMapping("/{taskId}/export")
    public ResponseEntity<byte[]> export(@PathVariable BigInteger taskId,
                                         @RequestParam(defaultValue = "all") String type) throws Exception {
        Map<String, Object> data = taskService.export(taskId, type);
        @SuppressWarnings("unchecked")
        List<AdvBatchItem> items = (List<AdvBatchItem>) data.get("items");
        byte[] bytes = buildReportExcel(items);
        String fileName = URLEncoder.encode("adv_batch_report_" + type + ".xlsx", StandardCharsets.UTF_8.name());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + fileName)
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    /** Excel标准模板下载 */
    @GetMapping("/template")
    public ResponseEntity<byte[]> template() throws Exception {
        String[] headers = {"对象类型", "ProfileID", "Marketplace", "CampaignID", "Campaign名称",
                "AdGroupID", "AdGroup名称", "KeywordID", "关键词", "匹配类型", "操作",
                "目标状态", "目标竞价", "目标预算", "目标默认竞价"};
        byte[] bytes = buildTemplateExcel(headers);
        String fileName = URLEncoder.encode("广告批量调整模板.xlsx", StandardCharsets.UTF_8.name());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + fileName)
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    // ===== 字段映射 =====
    @GetMapping("/mapping/list")
    public Result<List<AdvBatchFieldMapping>> mappingList() {
        return Result.success(fieldMappingService.listMappings(currentUser()));
    }

    @PostMapping("/mapping/save")
    public Result<Long> mappingSave(@RequestParam String name, @RequestParam String headerMapJson) {
        return Result.success(fieldMappingService.saveMapping(name, currentUser(), headerMapJson));
    }

    // ===== Excel 生成 =====
    private byte[] buildReportExcel(List<AdvBatchItem> items) throws Exception {
        String[] headers = {"文件", "Sheet", "行号", "账户", "活动", "广告组", "关键词",
                "对象类型", "当前状态", "目标状态", "当前竞价", "目标竞价", "当前预算", "目标预算",
                "匹配状态", "校验状态", "执行状态", "核验状态", "错误原因"};
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sh = wb.createSheet("执行报告");
            writeHeader(sh, 0, headers);
            int r = 1;
            for (AdvBatchItem it : items) {
                Row row = sh.createRow(r++);
                Object[] vals = {it.getFileName(), it.getSheetName(), it.getRowNo(),
                        it.getProfileid() == null ? "" : it.getProfileid().toString(),
                        it.getCampaignName(), it.getAdgroupName(), it.getKeywordText(),
                        it.getEntityType(), it.getStateBefore(), it.getStateTarget(),
                        it.getBidBefore(), it.getBidTarget(), it.getBudgetBefore(), it.getBudgetTarget(),
                        it.getMatchStatus(), it.getValidStatus(), it.getExecStatus(), it.getVerifyStatus(),
                        it.getExecMsg()};
                writeRow(row, vals);
            }
            return toBytes(wb);
        }
    }

    private byte[] buildTemplateExcel(String[] headers) throws Exception {
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sh = wb.createSheet("批量调整模板");
            writeHeader(sh, 0, headers);
            // 示例行
            Row demo = sh.createRow(1);
            Object[] vals = {"KEYWORD", "123456", "US", "", "示例活动", "", "示例广告组", "",
                    "示例关键词", "EXACT", "UPDATE", "paused", "1.5", "", ""};
            writeRow(demo, vals);
            return toBytes(wb);
        }
    }

    private void writeHeader(Sheet sh, int rowIdx, String[] headers) {
        Row h = sh.createRow(rowIdx);
        for (int i = 0; i < headers.length; i++) {
            Cell c = h.createCell(i);
            c.setCellValue(headers[i]);
        }
    }

    private void writeRow(Row row, Object[] vals) {
        for (int i = 0; i < vals.length; i++) {
            Cell c = row.createCell(i);
            Object v = vals[i];
            if (v == null) c.setCellValue("");
            else if (v instanceof Number) c.setCellValue(((Number) v).doubleValue());
            else c.setCellValue(v.toString());
        }
    }

    private byte[] toBytes(Workbook wb) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        wb.write(bos);
        return bos.toByteArray();
    }
}
