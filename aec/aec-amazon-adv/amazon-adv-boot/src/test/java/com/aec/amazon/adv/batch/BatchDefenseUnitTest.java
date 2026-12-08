package com.aec.amazon.adv.batch;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.dto.ValidationResult;
import com.aec.amazon.adv.batch.service.impl.AdChangeValidationServiceImpl;
import com.aec.amazon.adv.batch.service.impl.AdEntityMatchingServiceImpl;
import com.aec.amazon.adv.batch.service.impl.BatchFileServiceImpl;
import com.aec.amazon.adv.batch.service.impl.ExcelImportServiceImpl;
import com.aec.amazon.adv.batch.service.impl.FieldMappingServiceImpl;
import com.aec.amazon.adv.common.pojo.BaseException;
import com.aec.amazon.adv.sp.pojo.AmzAdvKeywords;
import com.aec.amazon.adv.sp.service.IAmzAdvAdGroupService;
import com.aec.amazon.adv.sp.service.IAmzAdvCampaignService;
import com.aec.amazon.adv.sp.service.IAmzAdvKeywordsService;

import tk.mybatis.mapper.entity.Example;

/**
 * 广告批量调整中心 —— 异常场景本地单元验证（不依赖真实 API / 数据库 / 网络）。
 * 覆盖任务书 5.2 安全验收与 G3 执行安全升级中的确定性防御逻辑：
 *   T1 匹配重名 AMBIGUOUS 阻断
 *   T2 校验：禁 DELETE/ARCHIVED、负数竞价、零预算、非法状态、字段白名单
 *   T3 Excel 公式注入清洗
 *   T4 ZIP Slip 路径穿越拒绝 / 嵌套 ZIP 拒绝
 *   T5 字段映射中英文表头归一化
 */
public class BatchDefenseUnitTest {

    /** 纯单测无 MyBatis 容器，需手动注册POJO表名映射，否则 new Example() 抛 MapperException */
    @BeforeAll
    static void initEntityTableMap() {
        tk.mybatis.mapper.entity.Config cfg = new tk.mybatis.mapper.entity.Config();
        tk.mybatis.mapper.mapperhelper.EntityHelper.initEntityNameMap(AmzAdvKeywords.class, cfg);
        tk.mybatis.mapper.mapperhelper.EntityHelper.initEntityNameMap(
                com.aec.amazon.adv.sp.pojo.AmzAdvCampaigns.class, cfg);
        tk.mybatis.mapper.mapperhelper.EntityHelper.initEntityNameMap(
                com.aec.amazon.adv.sp.pojo.AmzAdvAdgroups.class, cfg);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    // ===== T1 匹配引擎：重名阻断 =====
    @Test
    @DisplayName("T1 关键词名称命中多条应返回 AMBIGUOUS，绝不自动选取")
    void matchKeywordAmbiguousBlocked() throws Exception {
        AdEntityMatchingServiceImpl matcher = new AdEntityMatchingServiceImpl();
        IAmzAdvKeywordsService kwSvc = mock(IAmzAdvKeywordsService.class);
        IAmzAdvCampaignService campSvc = mock(IAmzAdvCampaignService.class);
        IAmzAdvAdGroupService agSvc = mock(IAmzAdvAdGroupService.class);
        setField(matcher, "keywordService", kwSvc);
        setField(matcher, "campaignService", campSvc);
        setField(matcher, "adGroupService", agSvc);

        when(kwSvc.selectByExample(any())).thenReturn(Arrays.asList(
                new AmzAdvKeywords(), new AmzAdvKeywords()));

        RawRow row = new RawRow();
        row.put(BatchConstants.F_ENTITY_TYPE, "KEYWORD");
        row.put(BatchConstants.F_KEYWORD_TEXT, "ambiguous keyword");

        com.aec.amazon.adv.batch.dto.MatchResult r = matcher.match(row);
        assertFalse(r.isMatched(), "重名时不得匹配成功");
        assertEquals(BatchConstants.MATCH_AMBIGUOUS, r.getStatus(), "重名必须返回 AMBIGUOUS");
        assertNull(r.getObjectId(), "重名时不得固化任何 Object ID");
    }

    @Test
    @DisplayName("T1b 关键词ID精确匹配命中多条同样阻断（不因有ID就放宽）")
    void matchByIdAmbiguousBlocked() throws Exception {
        AdEntityMatchingServiceImpl matcher = new AdEntityMatchingServiceImpl();
        IAmzAdvKeywordsService kwSvc = mock(IAmzAdvKeywordsService.class);
        setField(matcher, "keywordService", kwSvc);
        setField(matcher, "campaignService", mock(IAmzAdvCampaignService.class));
        setField(matcher, "adGroupService", mock(IAmzAdvAdGroupService.class));
        when(kwSvc.selectByExample(any())).thenReturn(Arrays.asList(
                new AmzAdvKeywords(), new AmzAdvKeywords()));

        RawRow row = new RawRow();
        row.put(BatchConstants.F_ENTITY_TYPE, "KEYWORD");
        row.put(BatchConstants.F_KEYWORD_ID, "123456");
        com.aec.amazon.adv.batch.dto.MatchResult r = matcher.match(row);
        assertEquals(BatchConstants.MATCH_AMBIGUOUS, r.getStatus());
    }

    // ===== T2 校验引擎 =====
    private RawRow baseRow(String entity) {
        RawRow r = new RawRow();
        r.put(BatchConstants.F_ENTITY_TYPE, entity);
        r.put(BatchConstants.F_OPERATION, "UPDATE");
        return r;
    }

    @Test
    @DisplayName("T2a 禁止 DELETE 操作")
    void rejectDelete() {
        RawRow r = baseRow("KEYWORD");
        r.put(BatchConstants.F_OPERATION, "DELETE");
        r.put(BatchConstants.F_BID + "_target", "1.0");
        ValidationResult v = new AdChangeValidationServiceImpl().validate(r);
        assertFalse(v.isValid());
        assertEquals("FORBIDDEN_OPERATION", v.getErrorType());
    }

    @Test
    @DisplayName("T2b 禁止 ARCHIVED 状态")
    void rejectArchivedState() {
        RawRow r = baseRow("CAMPAIGN");
        r.put(BatchConstants.F_STATE + "_target", "archived");
        ValidationResult v = new AdChangeValidationServiceImpl().validate(r);
        assertFalse(v.isValid());
        assertEquals("FORBIDDEN_STATE", v.getErrorType());
    }

    @Test
    @DisplayName("T2c 负竞价被拒")
    void rejectNegativeBid() {
        RawRow r = baseRow("KEYWORD");
        r.put(BatchConstants.F_BID + "_target", "-1");
        ValidationResult v = new AdChangeValidationServiceImpl().validate(r);
        assertFalse(v.isValid());
        assertEquals("INVALID_VALUE", v.getErrorType());
    }

    @Test
    @DisplayName("T2d 零预算被拒")
    void rejectZeroBudget() {
        RawRow r = baseRow("CAMPAIGN");
        r.put(BatchConstants.F_BUDGET + "_target", "0");
        ValidationResult v = new AdChangeValidationServiceImpl().validate(r);
        assertFalse(v.isValid());
        assertEquals("INVALID_VALUE", v.getErrorType());
    }

    @Test
    @DisplayName("T2e 字段白名单：KEYWORD 不支持 budget")
    void rejectFieldNotAllowed() {
        RawRow r = baseRow("KEYWORD");
        r.put(BatchConstants.F_BUDGET + "_target", "100");
        ValidationResult v = new AdChangeValidationServiceImpl().validate(r);
        assertFalse(v.isValid());
        assertEquals("INVALID_FIELD", v.getErrorType());
    }

    @Test
    @DisplayName("T2f 合法 state/bid 通过")
    void acceptValid() {
        RawRow r = baseRow("KEYWORD");
        r.put(BatchConstants.F_STATE + "_target", "paused");
        r.put(BatchConstants.F_BID + "_target", "1.50");
        ValidationResult v = new AdChangeValidationServiceImpl().validate(r);
        assertTrue(v.isValid(), v.getMsg());
    }

    // ===== T3 Excel 公式注入清洗 =====
    @Test
    @DisplayName("T3 公式注入字符(=,+,-,@)开头应被加单引号转义")
    void sanitizeFormulaInjection() throws Exception {
        ExcelImportServiceImpl svc = new ExcelImportServiceImpl();
        Method m = ExcelImportServiceImpl.class.getDeclaredMethod("sanitize", String.class);
        m.setAccessible(true);
        for (char t : new char[]{'=', '+', '-', '@'}) {
            String out = (String) m.invoke(svc, t + "1+1");
            assertTrue(out.startsWith("'"), "字符 " + t + " 开头应转义，实际=" + out);
        }
        assertEquals("normal", m.invoke(svc, "  normal  "));
        assertEquals("", m.invoke(svc, (String) null));
    }

    // ===== T4 ZIP 安全 =====
    @Test
    @DisplayName("T4a ZIP 路径穿越(../)条目被拒绝")
    void rejectZipSlip() throws Exception {
        // 构造一个含 ../ 条目的 ZIP
        byte[] zip = makeZip("../evil.xlsx", new byte[]{1, 2, 3});
        BatchFileServiceImpl svc = new BatchFileServiceImpl();
        org.springframework.mock.web.MockMultipartFile mf =
                new org.springframework.mock.web.MockMultipartFile("files", "test.zip", "application/zip", zip);
        Method m = BatchFileServiceImpl.class.getDeclaredMethod("safeExtractZip",
                org.springframework.web.multipart.MultipartFile.class);
        m.setAccessible(true);
        try {
            m.invoke(svc, mf);
            fail("含 ../ 的 ZIP 应被拒绝");
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(e.getCause() instanceof BaseException, "应抛 BaseException，实际=" + e.getCause());
            assertTrue(e.getCause().getMessage().contains("非法路径"), e.getCause().getMessage());
        }
    }

    @Test
    @DisplayName("T4b ZIP 内嵌套 ZIP 被拒绝")
    void rejectNestedZip() throws Exception {
        byte[] zip = makeZip("inner.zip", new byte[]{1, 2, 3});
        BatchFileServiceImpl svc = new BatchFileServiceImpl();
        org.springframework.mock.web.MockMultipartFile mf =
                new org.springframework.mock.web.MockMultipartFile("files", "test.zip", "application/zip", zip);
        Method m = BatchFileServiceImpl.class.getDeclaredMethod("safeExtractZip",
                org.springframework.web.multipart.MultipartFile.class);
        m.setAccessible(true);
        try {
            m.invoke(svc, mf);
            fail("嵌套 ZIP 应被拒绝");
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(e.getCause() instanceof BaseException);
            assertTrue(e.getCause().getMessage().contains("不允许再包含ZIP"));
        }
    }

    @Test
    @DisplayName("T4c 合法 ZIP 内 xlsx 正常解压")
    void acceptValidZip() throws Exception {
        byte[] zip = makeZip("data.xlsx", new byte[]{1, 2, 3});
        BatchFileServiceImpl svc = new BatchFileServiceImpl();
        org.springframework.mock.web.MockMultipartFile mf =
                new org.springframework.mock.web.MockMultipartFile("files", "ok.zip", "application/zip", zip);
        Method m = BatchFileServiceImpl.class.getDeclaredMethod("safeExtractZip",
                org.springframework.web.multipart.MultipartFile.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<?> out = (List<?>) m.invoke(svc, mf);
        assertEquals(1, out.size());
    }

    private byte[] makeZip(String entryName, byte[] content) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(bos);
        zos.putNextEntry(new java.util.zip.ZipEntry(entryName));
        zos.write(content);
        zos.closeEntry();
        zos.close();
        return bos.toByteArray();
    }

    // ===== T5 字段映射表头归一化 =====
    @Test
    @DisplayName("T5 中英文表头归一化到标准字段（含模板下载表头，S2-01已修复）")
    void headerNormalization() {
        FieldMappingServiceImpl svc = new FieldMappingServiceImpl();
        assertEquals(BatchConstants.F_PROFILE, svc.toStandard("ProfileID"));
        assertEquals(BatchConstants.F_PROFILE, svc.toStandard("广告账户"));
        assertEquals(BatchConstants.F_CAMPAIGN_ID, svc.toStandard("CampaignID"));
        assertEquals(BatchConstants.F_CAMPAIGN_NAME, svc.toStandard("CampaignName"));
        assertEquals(BatchConstants.F_ADGROUP_NAME, svc.toStandard("AdGroupName"));
        assertEquals(BatchConstants.F_DEFAULTBID, svc.toStandard("默认竞价"));
        assertEquals(BatchConstants.F_BID + "_target", svc.toStandard("目标竞价"));
        // S2-01 修复：模板下载里的 3 个表头现可正确归一化
        assertEquals(BatchConstants.F_CAMPAIGN_NAME, svc.toStandard("Campaign名称"), "S2-01：Campaign名称应识别");
        assertEquals(BatchConstants.F_ADGROUP_NAME, svc.toStandard("AdGroup名称"), "S2-01：AdGroup名称应识别");
        assertEquals(BatchConstants.F_DEFAULTBID, svc.toStandard("目标默认竞价"), "S2-01：目标默认竞价应识别");
    }
}
