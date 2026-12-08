package com.aec.amazon.adv.batch.service;
import java.util.List;
import java.util.Map;
import com.aec.amazon.adv.batch.pojo.AdvBatchFieldMapping;
/** 字段映射服务：中英文表头归一化 + 自定义映射保存/复用。 */
public interface IFieldMappingService {
    /** 用内置字典 + 可选自定义映射，把原始表头归一化为标准字段 */
    Map<String, String> normalize(Map<String, String> rawHeaders, Long mappingId);
    /** 单个原始表头文本 → 标准字段（未识别返回null） */
    String toStandard(String rawHeader);
    Map<String, String> getMappingJson(Long mappingId);
    List<AdvBatchFieldMapping> listMappings(String owner);
    Long saveMapping(String name, String owner, String headerMapJson);
    void increaseUseCount(Long mappingId);
}
