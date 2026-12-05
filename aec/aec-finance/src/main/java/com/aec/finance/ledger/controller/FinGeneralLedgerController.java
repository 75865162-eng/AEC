package com.aec.finance.ledger.controller;

import cn.hutool.core.bean.BeanUtil;
import com.aec.common.core.utils.poi.ExcelUtil;
import com.aec.common.core.web.controller.BaseController;
import com.aec.common.core.web.domain.Result;
import com.aec.common.core.web.page.TableDataInfo;
import com.aec.common.user.UserInfoContext;
import com.aec.util.GroupAccessUtil;
import com.aec.finance.ledger.domain.FinGeneralLedger;
import com.aec.finance.ledger.domain.dto.FinLedgerDTO;
import com.aec.finance.ledger.service.IFinGeneralLedgerService;
import com.aec.finance.setting.service.IFinAccountingSubjectsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 总账Controller
 * 
 * @author aec
 * @date 2025-11-04
 */
@RestController
@RequestMapping("/ledger")
public class FinGeneralLedgerController extends BaseController
{
    @Autowired
    private IFinGeneralLedgerService finGeneralLedgerService;
    @Autowired
    private IFinAccountingSubjectsService finAccountingSubjectsService;

    /** 越权校验：按总账主键查数据库真实归属 groupid，校验是否为当前用户可见租户。 */
    private void checkLedgerAccess(Long... ledgerIds) {
        if (ledgerIds == null || ledgerIds.length == 0) {
            return;
        }
        for (Long ledgerId : ledgerIds) {
            if (ledgerId == null) {
                continue;
            }
            FinGeneralLedger l = finGeneralLedgerService.selectFinGeneralLedgerByLedgerId(ledgerId);
            if (l == null) {
                continue;
            }
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), l.getGroupid());
        }
    }

    /**
     * 查询总账列表
     */
    @GetMapping("/list")
    public TableDataInfo list(FinGeneralLedger finGeneralLedger)
    {
        if (finGeneralLedger.getGroupid() != null && !finGeneralLedger.getGroupid().isEmpty()) {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), finGeneralLedger.getGroupid());
        }
        startPage();
        List<FinGeneralLedger> list = finGeneralLedgerService.selectFinGeneralLedgerList(finGeneralLedger);
        return getDataTable(list);
    }

    /**
     * 查询总账列表
     */
    @GetMapping("/listInfo")
    public TableDataInfo listInfo(FinLedgerDTO finGeneralLedger)
    {
        if (finGeneralLedger.getGroupid() != null && !finGeneralLedger.getGroupid().isEmpty()) {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), finGeneralLedger.getGroupid());
        }
        startPage();
        List<Map<String,Object>> list = finGeneralLedgerService.selectList(finGeneralLedger);//subjectId
        TableDataInfo page = getDataTable(list);
        finAccountingSubjectsService.setFinLedgerSubject(page);
        return page;
    }


    /**
     * 查询顶级科目总账汇总
     */
    @GetMapping("/topLevelSummary")
    public TableDataInfo topLevelSummary(FinLedgerDTO dto)
    {
        if (dto.getGroupid() != null && !dto.getGroupid().isEmpty()) {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), dto.getGroupid());
        }
        List<Map<String, Object>> list = finGeneralLedgerService.selectTopLevelSummary(dto);
        return getDataTable(list);
    }

    /**
     * 查询顶级科目总账汇总（完整数据，包含期初余额、本期合计、本年累计）
     */
    @GetMapping("/topLevelSummaryFull")
    public TableDataInfo topLevelSummaryFull(FinLedgerDTO dto)
    {
        if (dto.getGroupid() != null && !dto.getGroupid().isEmpty()) {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), dto.getGroupid());
        }
        List<Map<String, Object>> list = finGeneralLedgerService.selectTopLevelSummaryFull(dto);
        return getDataTable(list);
    }

    /**
     * 导出总账列表
     */
    @PostMapping("/export")
    public void export(HttpServletResponse response, FinLedgerDTO dto)
    {
        if (dto.getGroupid() != null && !dto.getGroupid().isEmpty()) {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), dto.getGroupid());
        }
        List<Map<String, Object>> list = finGeneralLedgerService.selectList(dto);
        List<FinGeneralLedger> ledgerList = new ArrayList<>(); // Changed from ExcelUtil<FinGeneralLedger> to ExcelUtil<Map<String, Object>>
        for (Map<String, Object> map : list) {
            FinGeneralLedger finGeneralLedger = new FinGeneralLedger() ;
            BeanUtil.fillBeanWithMap(map, finGeneralLedger, true);
            ledgerList.add(finGeneralLedger);
        }
        ExcelUtil<FinGeneralLedger> util = new ExcelUtil<FinGeneralLedger>(FinGeneralLedger.class);
        util.exportExcel(response, ledgerList, "总账数据");
    }

    /**
     * 获取总账详细信息
     */
    @GetMapping(value = "/{ledgerId}")
    public Result getInfo(@PathVariable("ledgerId") Long ledgerId)
    {
        checkLedgerAccess(ledgerId);
        return success(finGeneralLedgerService.selectFinGeneralLedgerByLedgerId(ledgerId));
    }

    /**
     * 新增总账
     */
    @PostMapping
    public Result add(@RequestBody FinGeneralLedger finGeneralLedger)
    {
        GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), finGeneralLedger.getGroupid());
        return toResult(finGeneralLedgerService.insertFinGeneralLedger(finGeneralLedger));
    }

    /**
     * 修改总账
     */
    @PutMapping
    public Result edit(@RequestBody FinGeneralLedger finGeneralLedger)
    {
        if (finGeneralLedger.getLedgerId() != null) {
            checkLedgerAccess(finGeneralLedger.getLedgerId());
        } else {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), finGeneralLedger.getGroupid());
        }
        return toResult(finGeneralLedgerService.updateFinGeneralLedger(finGeneralLedger));
    }

    /**
     * 删除总账
     */
	@DeleteMapping("/{ledgerIds}")
    public Result remove(@PathVariable Long[] ledgerIds)
    {
        checkLedgerAccess(ledgerIds);
        return toResult(finGeneralLedgerService.deleteFinGeneralLedgerByLedgerIds(ledgerIds));
    }

    /**
     * 重建总账 - 从凭证分录重新汇总
     */
    @PostMapping("/rebuild")
    public Result rebuild(@RequestParam("groupid") String groupid)
    {
        GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), groupid);
        try {
            int count = finGeneralLedgerService.rebuildGeneralLedger(groupid);
            return success("重建完成，共生成 " + count + " 条总账记录");
        } catch (Exception e) {
            return error("重建失败：" + e.getMessage());
        }
    }

    /**
     * 验证总账公式：期初余额 + 本期借方 - 本期贷方 = 期末余额
     */
    @GetMapping("/verify")
    public Result verify(@RequestParam("groupid") String groupid)
    {
        GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), groupid);
        List<Map<String, Object>> errors = finGeneralLedgerService.verifyLedgerFormula(groupid);
        if (errors.isEmpty()) {
            return success("验证通过，所有记录都满足公式：期初余额 + 本期借方 - 本期贷方 = 期末余额");
        } else {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("message", "发现 " + errors.size() + " 条记录不满足公式");
            result.put("errors", errors);
            return success(result);
        }
    }
}
