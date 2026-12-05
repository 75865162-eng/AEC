package com.aec.finance.voucher.controller;

import com.aec.common.core.utils.poi.ExcelUtil;
import com.aec.common.core.web.controller.BaseController;
import com.aec.common.core.web.domain.Result;
import com.aec.common.core.web.page.TableDataInfo;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;
import com.aec.util.GroupAccessUtil;
import com.aec.finance.setting.service.IFinAccountingSubjectsService;
import com.aec.finance.util.QueryParamUtil;
import com.aec.finance.voucher.domain.FinVouchers;
import com.aec.finance.voucher.domain.dto.FinVoucherDTO;
import com.aec.finance.voucher.service.IFinVouchersService;
import com.aec.finance.voucher.service.util.BatchPostingResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Date;
import java.util.List;

/**
 * 记账凭证Controller
 *
 * @author aec
 * @date 2025-11-04
 */
@RestController
@RequestMapping("/vouchers")
public class FinVouchersController extends BaseController
{
    @Autowired
    private IFinVouchersService finVouchersService;
    @Autowired
    private IFinAccountingSubjectsService finAccountingSubjectsService;
    /**
     * 查询记账凭证列表
     */
    @GetMapping("/list")
    public TableDataInfo list(FinVoucherDTO dto)
    {
        // 越权校验：查询条件中的 groupid 必须为用户可见租户
        if (dto.getGroupid() != null && !dto.getGroupid().isEmpty()) {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), dto.getGroupid());
        }
        startPage();
        handlerDatePeriod(dto);
        List<FinVouchers> list = finVouchersService.selectFinVouchersList(dto);
        finAccountingSubjectsService.setFinVoucherSubject(list);
        return getDataTable(list);
    }


    /**
     * 导出记账凭证列表
     */
    @PostMapping("/export")
    public void export(HttpServletResponse response, FinVoucherDTO dto)
    {   handlerDatePeriod(dto);
        List<FinVouchers> list = finVouchersService.selectFinVouchersList(dto);
        ExcelUtil<FinVouchers> util = new ExcelUtil<FinVouchers>(FinVouchers.class);
        util.exportExcel(response, list, "记账凭证数据");
    }

    /**
     * 查询下一个凭证号
     */
    @PostMapping(value = "/nextVoucherNo")
    public Result selectNextVoucherNo(@RequestBody FinVouchers finVouchers)
    {
        if (finVouchers.getGroupid() != null) {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), finVouchers.getGroupid());
        }
        return success(finVouchersService.selectNextVoucherNo(finVouchers));
    }

    /**
     * 获取记账凭证详细信息
     */
    @GetMapping(value = "/{voucherId}")
    public Result getInfo(@PathVariable("voucherId") Long voucherId)
    {
        checkVoucherAccess(voucherId);
        return success(finVouchersService.selectFinVouchersByVoucherId(voucherId));
    }

    /**
     * 新增记账凭证
     */
    @PostMapping
    public Result add(@RequestBody FinVouchers finVouchers)
    {
        UserInfo userinfo = UserInfoContext.get();
        // 越权校验：新增凭证的 groupid 必须为用户可见租户
        GroupAccessUtil.requireGroupAccess(userinfo, finVouchers.getGroupid());
        finVouchers.setPreparerBy(userinfo.getUserName());
        if (finVouchers.getDataSource() == null) {
            finVouchers.setDataSource(1); // 默认手动录入
        }
        return toResult(finVouchersService.insertFinVouchers(finVouchers));
    }

    @PostMapping("/files")
    public Result filesUpdate(@RequestBody FinVouchers finVouchers)
    {
        if (finVouchers.getVoucherId() != null) {
            checkVoucherAccess(finVouchers.getVoucherId());
        } else {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), finVouchers.getGroupid());
        }
        return toResult(finVouchersService.filesFinVouchers(finVouchers));
    }

    /**
     * 修改记账凭证
     */
    @PutMapping
    public Result edit(@RequestBody FinVouchers finVouchers)
    {
        if (finVouchers.getVoucherId() != null) {
            checkVoucherAccess(finVouchers.getVoucherId());
        } else {
            GroupAccessUtil.requireGroupAccess(UserInfoContext.get(), finVouchers.getGroupid());
        }
        return toResult(finVouchersService.updateFinVouchers(finVouchers));
    }

    /**
     * 删除记账凭证
     */
    @DeleteMapping("/{voucherIds}")
    public Result remove(@PathVariable Long[] voucherIds)
    {
        checkVoucherAccess(voucherIds);
        return toResult(finVouchersService.deleteFinVouchersByVoucherIds(voucherIds));
    }
    /**
     * 越权校验（2026-12-05 安全整改）：按凭证主键查数据库真实归属 groupid，
     * 校验是否在当前登录用户可见的租户范围内。凡按主键 get/edit/delete/approve/pass 均调用。
     * 使用数据库真实 groupid 而非前端传参，避免篡改。
     */
    private void checkVoucherAccess(Long... voucherIds) {
        if (voucherIds == null || voucherIds.length == 0) {
            return;
        }
        UserInfo user = UserInfoContext.get();
        for (Long voucherId : voucherIds) {
            if (voucherId == null) {
                continue;
            }
            FinVouchers v = finVouchersService.selectFinVouchersByVoucherId(voucherId);
            if (v == null) {
                continue; // 记录不存在交由后续业务处理返回
            }
            GroupAccessUtil.requireGroupAccess(user, v.getGroupid());
        }
    }

    private  void handlerDatePeriod(FinVoucherDTO finVoucherEntries){
        if(finVoucherEntries.getVoucherId()!=null){
            return;
        }
        Date[] dateRange = QueryParamUtil.parseDatePeriodRange(finVoucherEntries.getStartPeriod(), finVoucherEntries.getEndPeriod());
        Date startDate = dateRange[0];
        Date endDate = dateRange[1];
        finVoucherEntries.setStartDate(startDate);
        finVoucherEntries.setEndDate(endDate);
    }


    /**
     * 审核记账凭证
     */
    @PostMapping("/approve")
    public Result approve(@RequestBody List<Long> finVoucherIds)
    {
        if (finVoucherIds != null && finVoucherIds.size() > 0) {
            checkVoucherAccess(finVoucherIds.toArray(new Long[0]));
            int result = finVouchersService.approveFinVouchers(finVoucherIds);
            return success(result);
        } else {
            return error("请正确选择凭证！");
        }
    }


    /*
     * 记账凭证过账
     * */

    @PostMapping("/passVouchers")
    public Result passVouchers(@RequestBody List<Long> finVoucherIds) {
        if (finVoucherIds != null && finVoucherIds.size() > 0) {
            checkVoucherAccess(finVoucherIds.toArray(new Long[0]));
            BatchPostingResult result = finVouchersService.batchPostVouchers(finVoucherIds);
            if(result.getFailureVouchers().size()==0){
                return success(result);
            }else{
                return error("以下凭证过账失败："+result.getFailureVouchers());
            }
        } else {
            return error("请正确选择凭证！");
        }
    }
}
