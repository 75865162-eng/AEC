package com.aec.amazon.adv.batch.service;
import java.util.List;
import java.util.Map;
import com.aec.amazon.adv.batch.dto.ItemDraft;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
/** 修改预览：逐行构建预览、筛选、勾选、改值重校验、导出。 */
public interface IAdChangePreviewService {
    /** 由标准化行 + 匹配/校验结果构建明细并落库 */
    List<AdvBatchItem> buildItems(java.math.BigInteger taskId, List<ItemDraft> drafts);
    List<AdvBatchItem> queryPreview(java.math.BigInteger taskId, Map<String, Object> filters);
    void updateSelection(java.math.BigInteger taskId, List<Map<String, Object>> selections);
    void revalidateItem(java.math.BigInteger itemId, String targetField, String targetValue);
    /** 从本地数据补齐执行前值(before)：已执行项取操作日志beforeobject，未执行项取实体表当前值。仅补空值，不调API */
    int backfillBeforeFromLocal(java.math.BigInteger taskId);
}
