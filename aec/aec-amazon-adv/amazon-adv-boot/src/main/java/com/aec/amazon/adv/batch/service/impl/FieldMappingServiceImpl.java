package com.aec.amazon.adv.batch.service.impl;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dao.AdvBatchFieldMappingMapper;
import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.pojo.AdvBatchFieldMapping;
import com.aec.amazon.adv.batch.service.IFieldMappingService;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import jakarta.annotation.Resource;
import tk.mybatis.mapper.entity.Example;

/**
 * 字段映射：内置中英文表头字典 + 用户自定义映射（保存/复用）。
 * 归一化是确定性规则，不含AI自由生成。
 */
@Service
public class FieldMappingServiceImpl implements IFieldMappingService {

    @Resource
    private AdvBatchFieldMappingMapper mappingMapper;

    /** 内置表头字典：key=归一化后的小写无空格表头, value=标准字段 */
    private static final Map<String, String> DICT = new HashMap<String, String>();
    static {
        // Profile / Marketplace
        DICT.put("profileid", BatchConstants.F_PROFILE);
        DICT.put("profile", BatchConstants.F_PROFILE);
        DICT.put("广告档案", BatchConstants.F_PROFILE);
        DICT.put("广告账户", BatchConstants.F_PROFILE);
        DICT.put("账户", BatchConstants.F_PROFILE);
        DICT.put("marketplace", BatchConstants.F_MARKETPLACE);
        DICT.put("站点", BatchConstants.F_MARKETPLACE);
        // Campaign
        DICT.put("campaignid", BatchConstants.F_CAMPAIGN_ID);
        DICT.put("活动id", BatchConstants.F_CAMPAIGN_ID);
        DICT.put("广告活动id", BatchConstants.F_CAMPAIGN_ID);
        DICT.put("campaignname", BatchConstants.F_CAMPAIGN_NAME);
        DICT.put("campaign名称", BatchConstants.F_CAMPAIGN_NAME); // 模板下载表头，S2-01修复
        DICT.put("活动名称", BatchConstants.F_CAMPAIGN_NAME);
        DICT.put("广告活动", BatchConstants.F_CAMPAIGN_NAME);
        DICT.put("活动", BatchConstants.F_CAMPAIGN_NAME);
        // AdGroup
        DICT.put("adgroupid", BatchConstants.F_ADGROUP_ID);
        DICT.put("广告组id", BatchConstants.F_ADGROUP_ID);
        DICT.put("groupid", BatchConstants.F_ADGROUP_ID);
        DICT.put("adgroupname", BatchConstants.F_ADGROUP_NAME);
        DICT.put("adgroup名称", BatchConstants.F_ADGROUP_NAME); // 模板下载表头，S2-01修复
        DICT.put("广告组名称", BatchConstants.F_ADGROUP_NAME);
        DICT.put("广告组", BatchConstants.F_ADGROUP_NAME);
        // Keyword
        DICT.put("keywordid", BatchConstants.F_KEYWORD_ID);
        DICT.put("关键词id", BatchConstants.F_KEYWORD_ID);
        DICT.put("keyword", BatchConstants.F_KEYWORD_TEXT);
        DICT.put("keywordtext", BatchConstants.F_KEYWORD_TEXT);
        DICT.put("关键词", BatchConstants.F_KEYWORD_TEXT);
        DICT.put("关键词文本", BatchConstants.F_KEYWORD_TEXT);
        DICT.put("matchtype", BatchConstants.F_MATCH_TYPE);
        DICT.put("匹配类型", BatchConstants.F_MATCH_TYPE);
        DICT.put("匹配方式", BatchConstants.F_MATCH_TYPE);
        DICT.put("targetid", BatchConstants.F_TARGET_ID);
        DICT.put("商品投放id", BatchConstants.F_TARGET_ID);
        DICT.put("投放id", BatchConstants.F_TARGET_ID);
        // Entity / Operation
        DICT.put("entitytype", BatchConstants.F_ENTITY_TYPE);
        DICT.put("对象类型", BatchConstants.F_ENTITY_TYPE);
        DICT.put("operation", BatchConstants.F_OPERATION);
        DICT.put("操作", BatchConstants.F_OPERATION);
        // Field values
        DICT.put("state", BatchConstants.F_STATE);
        DICT.put("状态", BatchConstants.F_STATE);
        DICT.put("当前状态", BatchConstants.F_STATE + "_before");
        DICT.put("目标状态", BatchConstants.F_STATE + "_target");
        DICT.put("bid", BatchConstants.F_BID);
        DICT.put("竞价", BatchConstants.F_BID);
        DICT.put("当前竞价", BatchConstants.F_BID + "_before");
        DICT.put("目标竞价", BatchConstants.F_BID + "_target");
        DICT.put("budget", BatchConstants.F_BUDGET);
        DICT.put("预算", BatchConstants.F_BUDGET);
        DICT.put("当前预算", BatchConstants.F_BUDGET + "_before");
        DICT.put("目标预算", BatchConstants.F_BUDGET + "_target");
        DICT.put("defaultbid", BatchConstants.F_DEFAULTBID);
        DICT.put("默认竞价", BatchConstants.F_DEFAULTBID);
        DICT.put("目标默认竞价", BatchConstants.F_DEFAULTBID); // 模板下载表头，S2-01修复：校验读defaultbid_target/defaultbid
        DICT.put("placement", BatchConstants.F_PLACEMENT);
        DICT.put("广告位", BatchConstants.F_PLACEMENT);
        DICT.put("percentage", BatchConstants.F_PERCENTAGE);
        DICT.put("百分比", BatchConstants.F_PERCENTAGE);
        // 备注/原因：模板「备注」列 -> 前端「原因」列展示（落库 exec_msg）
        DICT.put("备注", BatchConstants.F_REMARK);
        DICT.put("原因", BatchConstants.F_REMARK);
        DICT.put("remark", BatchConstants.F_REMARK);
        DICT.put("reason", BatchConstants.F_REMARK);
    }

    @Override
    public String toStandard(String rawHeader) {
        String key = norm(rawHeader);
        String std = DICT.get(key);
        if (std == null) {
            for (Map.Entry<String, String> d : DICT.entrySet()) {
                if (key.startsWith(d.getKey())) { std = d.getValue(); break; }
            }
        }
        return std;
    }

    /** 归一化表头文本：去空格/下划线/括号，转小写 */
    private String norm(String raw) {
        if (raw == null) return "";
        return raw.trim().toLowerCase()
                .replaceAll("[\\s_\\-()（）]", "");
    }

    @Override
    public Map<String, String> normalize(Map<String, String> rawHeaders, Long mappingId) {
        Map<String, String> custom = getMappingJson(mappingId);
        Map<String, String> result = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> e : rawHeaders.entrySet()) {
            String key = norm(e.getKey());
            String std = (custom != null && custom.containsKey(key)) ? custom.get(key) : null;
            if (std == null) std = toStandard(e.getKey());
            if (std != null) result.put(std, e.getValue());
        }
        return result;
    }

    @Override
    public Map<String, String> getMappingJson(Long mappingId) {
        if (mappingId == null) return null;
        AdvBatchFieldMapping m = mappingMapper.selectByPrimaryKey(BigInteger.valueOf(mappingId));
        if (m == null || m.getHeaderMap() == null) return null;
        JSONObject obj = JSON.parseObject(m.getHeaderMap());
        Map<String, String> map = new HashMap<String, String>();
        for (String k : obj.keySet()) {
            map.put(norm(k), obj.getString(k));
        }
        return map;
    }

    @Override
    public List<AdvBatchFieldMapping> listMappings(String owner) {
        Example e = new Example(AdvBatchFieldMapping.class);
        if (owner != null && !owner.isEmpty()) {
            e.createCriteria().andEqualTo("owner", owner);
        }
        e.setOrderByClause("use_count desc, create_time desc");
        return mappingMapper.selectByExample(e);
    }

    @Override
    public Long saveMapping(String name, String owner, String headerMapJson) {
        AdvBatchFieldMapping m = new AdvBatchFieldMapping();
        m.setMapName(name);
        m.setOwner(owner);
        m.setHeaderMap(headerMapJson);
        m.setUseCount(0);
        m.setCreateTime(new Date());
        mappingMapper.insertSelective(m);
        return m.getId() == null ? null : m.getId().longValue();
    }

    @Override
    public void increaseUseCount(Long mappingId) {
        if (mappingId == null) return;
        AdvBatchFieldMapping m = mappingMapper.selectByPrimaryKey(BigInteger.valueOf(mappingId));
        if (m != null) {
            m.setUseCount(m.getUseCount() == null ? 1 : m.getUseCount() + 1);
            m.setUpdateTime(new Date());
            mappingMapper.updateByPrimaryKeySelective(m);
        }
    }
}
