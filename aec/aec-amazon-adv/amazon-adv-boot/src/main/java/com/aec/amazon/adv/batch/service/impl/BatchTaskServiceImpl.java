package com.aec.amazon.adv.batch.service.impl;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.aec.amazon.adv.batch.dao.AdvBatchItemMapper;
import com.aec.amazon.adv.batch.dao.AdvBatchTaskMapper;
import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.dto.ItemDraft;
import com.aec.amazon.adv.batch.dto.MatchResult;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.dto.ValidationResult;
import com.aec.amazon.adv.batch.pojo.AdvBatchFile;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
import com.aec.amazon.adv.batch.pojo.AdvBatchTask;
import com.aec.amazon.adv.batch.service.IBatchFileService;
import com.aec.amazon.adv.batch.service.IBatchTaskService;
import com.aec.amazon.adv.batch.service.IAdChangeAuditService;
import com.aec.amazon.adv.batch.service.IAdChangeExecutionService;
import com.aec.amazon.adv.batch.service.IAdChangePreviewService;
import com.aec.amazon.adv.batch.service.IAdChangeValidationService;
import com.aec.amazon.adv.batch.service.IAdChangeVerificationService;
import com.aec.amazon.adv.batch.service.IAdEntityMatchingService;
import com.aec.amazon.adv.batch.service.IExcelImportService;
import com.aec.amazon.adv.batch.service.IFieldMappingService;
import com.aec.amazon.adv.common.pojo.BaseException;

import jakarta.annotation.Resource;
import tk.mybatis.mapper.entity.Example;

/**
 * 任务管理门面：编排上传→解析→标准化→匹配→校验→预览→确认执行→核验→报告→重跑。
 * 权限：上传/预览普通运营可做；confirm()执行前校验执行权限。
 */
@Service
public class BatchTaskServiceImpl implements IBatchTaskService {

    @Resource private AdvBatchTaskMapper taskMapper;
    @Resource private AdvBatchItemMapper itemMapper;
    @Resource private IBatchFileService fileService;
    @Resource private IExcelImportService excelImportService;
    @Resource private IFieldMappingService fieldMappingService;
    @Resource private IAdEntityMatchingService matchingService;
    @Resource private IAdChangeValidationService validationService;
    @Resource private IAdChangePreviewService previewService;
    @Resource private IAdChangeExecutionService executionService;
    @Resource private IAdChangeVerificationService verificationService;
    @Resource private IAdChangeAuditService auditService;

    @Override
    public AdvBatchTask createTask(String taskName, String profileid, String marketplace, String campaignType,
                                   Long mappingId, MultipartFile[] files, String user) {
        // 第一期仅SP
        if (campaignType != null && !BatchConstants.TYPE_SP.equalsIgnoreCase(campaignType)) {
            throw new BaseException("第一期仅支持Sponsored Products(SP)");
        }
        // 1. 落任务
        AdvBatchTask task = new AdvBatchTask();
        task.setTaskName(taskName);
        if (profileid != null && !profileid.trim().isEmpty()) {
            try { task.setProfileid(new BigInteger(profileid.trim())); } catch (Exception e) { throw new BaseException("ProfileID格式非法"); }
        }
        task.setMarketplace(marketplace);
        task.setCampaignType(BatchConstants.TYPE_SP);
        task.setUploader(user);
        task.setUploadTime(new Date());
        task.setTaskStatus(BatchConstants.TASK_PREVIEW);
        task.setVerifyStatus(BatchConstants.VERIFY_PENDING);
        task.setCreateTime(new Date());
        taskMapper.insertSelective(task);
        BigInteger taskId = task.getId();

        // 2. 保存文件（含ZIP安全解压）
        List<AdvBatchFile> files2 = fileService.saveFiles(taskId, files, user);
        task.setFileCount(files2.size());

        // 3. 解析 + 标准化 + 匹配 + 校验 + 落明细
        List<ItemDraft> drafts = new ArrayList<ItemDraft>();
        int totalRows = 0, validRows = 0, errorRows = 0;
        Map<String, String> customMap = mappingId == null ? null : fieldMappingService.getMappingJson(mappingId);
        for (AdvBatchFile f : files2) {
            // 先用内置+自定义字典归一化表头
            Map<String, String> rawHeaders = excelImportService.detectHeaders(f);
            Map<String, String> headerMap = normalizeHeaders(rawHeaders, customMap);
            List<RawRow> rows = excelImportService.parseFile(f, headerMap);
            for (RawRow row : rows) {
                totalRows++;
                // 补充任务级profile（表内未填时）
                if (!row.has(BatchConstants.F_PROFILE) && task.getProfileid() != null) {
                    row.put(BatchConstants.F_PROFILE, task.getProfileid().toString());
                }
                MatchResult match = matchingService.match(row);
                ValidationResult valid = validationService.validate(row);
                drafts.add(new ItemDraft(row, match, valid));
                if (match.isMatched() && valid.isValid()) validRows++; else errorRows++;
            }
        }
        previewService.buildItems(taskId, drafts);
        task.setTotalRows(totalRows);
        task.setValidRows(validRows);
        task.setErrorRows(errorRows);
        task.setUpdateTime(new Date());
        taskMapper.updateByPrimaryKeySelective(task);
        if (mappingId != null) fieldMappingService.increaseUseCount(mappingId);
        auditService.log(taskId, "UPLOAD", user, "创建任务并解析" + totalRows + "行", null);
        return taskMapper.selectByPrimaryKey(taskId);
    }

    /** 把 col索引->表头文本 转为 col索引->标准字段；自定义映射优先 */
    private Map<String, String> normalizeHeaders(Map<String, String> rawHeaders, Map<String, String> customMap) {
        Map<String, String> colToStd = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> e : rawHeaders.entrySet()) {
            String colKey = e.getKey();          // col0/col1...
            String headerText = e.getValue();     // 原始表头文本
            String std = null;
            if (customMap != null) {
                String key = headerText.trim().toLowerCase().replaceAll("[\\s_\\-()（）]", "");
                std = customMap.get(key);
            }
            if (std == null) std = fieldMappingService.toStandard(headerText);
            if (std != null) colToStd.put(colKey, std);
        }
        return colToStd;
    }

    @Override
    public List<AdvBatchTask> listTasks(Map<String, Object> filters) {
        Example e = new Example(AdvBatchTask.class);
        if (filters != null && filters.get("taskStatus") != null && !filters.get("taskStatus").toString().isEmpty()) {
            e.createCriteria().andEqualTo("taskStatus", filters.get("taskStatus"));
        }
        e.setOrderByClause("create_time desc");
        return taskMapper.selectByExample(e);
    }

    @Override
    public AdvBatchTask getTask(BigInteger taskId) {
        return taskMapper.selectByPrimaryKey(taskId);
    }

    @Override
    public void updateSelection(BigInteger taskId, List<Map<String, Object>> selections) {
        previewService.updateSelection(taskId, selections);
    }

    @Override
    public List<AdvBatchItem> previewItems(BigInteger taskId, Map<String, Object> filters) {
        return previewService.queryPreview(taskId, filters);
    }

    @Override
    public AdvBatchItem getItem(BigInteger itemId) {
        return itemMapper.selectByPrimaryKey(itemId);
    }

    @Override
    public void revalidateItem(BigInteger itemId, String field, String value) {
        previewService.revalidateItem(itemId, field, value);
    }

    @Override
    public Map<String, Object> confirm(BigInteger taskId, String user) {
        // 执行权限校验：UserInfo.roles 需含执行角色之一
        requireExecPermission();
        AdvBatchTask task = taskMapper.selectByPrimaryKey(taskId);
        if (task == null) throw new BaseException("任务不存在");
        task.setConfirmer(user);
        task.setConfirmTime(new Date());
        taskMapper.updateByPrimaryKeySelective(task);
        auditService.log(taskId, "CONFIRM", user, "人工确认执行", null);
        // 执行
        Map<String, Object> execResult = executionService.execute(taskId, user);
        // 核验
        Object execId = execResult.get("execId");
        if (execId != null) {
            verificationService.verifyExecution(new BigInteger(execId.toString()));
        }
        Map<String, Object> result = new HashMap<String, Object>(execResult);
        AdvBatchTask updated = taskMapper.selectByPrimaryKey(taskId);
        result.put("verifyStatus", updated.getVerifyStatus());
        result.put("taskStatus", updated.getTaskStatus());
        return result;
    }

    /** 执行权限：从UserInfoContext取roles，含admin/adv_manager/ad_operator之一 */
    private void requireExecPermission() {
        com.aec.common.user.UserInfo user = com.aec.common.user.UserInfoContext.get();
        if (user == null) {
            throw new BaseException("当前账号无批量执行权限");
        }
        // 系统管理员天然具备执行权限（与 admin 模块 isadmin 判定一致：usertype=admin）
        String usertype = user.getUsertype();
        if (usertype != null && "admin".equalsIgnoreCase(usertype.trim())) return;
        List<String> roles = user.getRoles();
        if (roles != null) {
            for (String r : BatchConstants.EXEC_ROLES) {
                for (String ur : roles) {
                    if (ur != null && r.equalsIgnoreCase(ur.trim())) return;
                }
            }
        }
        throw new BaseException("当前账号无批量执行权限（需管理员或广告执行角色）");
    }

    @Override
    public void cancel(BigInteger taskId, String user) {
        executionService.cancel(taskId, user);
    }

    @Override
    public Map<String, Object> report(BigInteger taskId) {
        AdvBatchTask t = taskMapper.selectByPrimaryKey(taskId);
        if (t == null) throw new BaseException("任务不存在");
        // 改前值本地补齐(仅补空值)：已执行项取操作日志执行前快照，未执行项取实体表当前值。不调API。
        try { previewService.backfillBeforeFromLocal(taskId); } catch (Exception ignore) {}
        Example ie = new Example(AdvBatchItem.class);
        ie.createCriteria().andEqualTo("taskId", taskId);
        List<AdvBatchItem> items = itemMapper.selectByExample(ie);
        int verified = 0, mismatch = 0, pending = 0, failed = 0, success = 0, campaign = 0, adgroup = 0, keyword = 0;
        for (AdvBatchItem it : items) {
            if (BatchConstants.VERIFY_VERIFIED.equals(it.getVerifyStatus())) verified++;
            if (BatchConstants.VERIFY_MISMATCH.equals(it.getVerifyStatus())) mismatch++;
            if (BatchConstants.VERIFY_PENDING.equals(it.getVerifyStatus())) pending++;
            if (BatchConstants.EXEC_FAILED.equals(it.getExecStatus())) failed++;
            // 与明细同口径：实时统计执行成功数，避免快照延迟导致"统计0但明细有SUCCESS"
            if (BatchConstants.EXEC_SUCCESS.equals(it.getExecStatus())) success++;
            if (BatchConstants.ENTITY_CAMPAIGN.equals(it.getEntityType())) campaign++;
            else if (BatchConstants.ENTITY_ADGROUP.equals(it.getEntityType())) adgroup++;
            else if (BatchConstants.ENTITY_KEYWORD.equals(it.getEntityType())) keyword++;
        }
        Map<String, Object> r = new HashMap<String, Object>();
        r.put("task", t);
        r.put("total", items.size());
        r.put("success", success);
        r.put("failed", failed);
        r.put("verified", verified);
        r.put("mismatch", mismatch);
        r.put("pending", pending);
        r.put("campaigns", campaign);
        r.put("adgroups", adgroup);
        r.put("keywords", keyword);
        r.put("items", items);
        return r;
    }

    @Override
    public Map<String, Object> retryFailed(BigInteger taskId, String user) {
        requireExecPermission();
        // 把失败项重置为待执行且取消勾选由用户重新勾选；这里仅重置状态供重新执行
        Example ie = new Example(AdvBatchItem.class);
        Example.Criteria c = ie.createCriteria().andEqualTo("taskId", taskId)
                .andEqualTo("execStatus", BatchConstants.EXEC_FAILED)
                .andEqualTo("validStatus", BatchConstants.VALID)
                .andEqualTo("matchStatus", BatchConstants.MATCHED);
        List<AdvBatchItem> failed = itemMapper.selectByExample(ie);
        for (AdvBatchItem it : failed) {
            it.setExecStatus(BatchConstants.EXEC_PENDING);
            it.setSelected(1);
            itemMapper.updateByPrimaryKeySelective(it);
        }
        auditService.log(taskId, "RETRY_RESET", user, "重置失败项" + failed.size() + "条", null);
        AdvBatchTask t = taskMapper.selectByPrimaryKey(taskId);
        t.setTaskStatus(BatchConstants.TASK_PREVIEW);
        taskMapper.updateByPrimaryKeySelective(t);
        Map<String, Object> r = new HashMap<String, Object>();
        r.put("reset", failed.size());
        return r;
    }

    @Override
    public Map<String, Object> export(BigInteger taskId, String type) {
        // 导出由Controller生成Excel字节，此处返回数据集
        Example ie = new Example(AdvBatchItem.class);
        ie.createCriteria().andEqualTo("taskId", taskId);
        List<AdvBatchItem> items = itemMapper.selectByExample(ie);
        List<AdvBatchItem> filtered = new ArrayList<AdvBatchItem>();
        for (AdvBatchItem it : items) {
            boolean include = false;
            if ("all".equals(type)) include = true;
            else if ("success".equals(type)) include = BatchConstants.EXEC_SUCCESS.equals(it.getExecStatus());
            else if ("failed".equals(type)) include = BatchConstants.EXEC_FAILED.equals(it.getExecStatus());
            else if ("pending".equals(type)) include = BatchConstants.VERIFY_PENDING.equals(it.getVerifyStatus());
            if (include) filtered.add(it);
        }
        Map<String, Object> r = new HashMap<String, Object>();
        r.put("items", filtered);
        r.put("type", type);
        return r;
    }
}
