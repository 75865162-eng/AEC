package com.aec.amazon.adv.batch.service;
import java.util.List;
import java.util.Map;
import org.springframework.web.multipart.MultipartFile;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
import com.aec.amazon.adv.batch.pojo.AdvBatchTask;
/** 任务管理门面：创建/上传/预览/确认/报告/取消/重跑，编排各服务。 */
public interface IBatchTaskService {
    AdvBatchTask createTask(String taskName, String profileid, String marketplace, String campaignType,
                            Long mappingId, MultipartFile[] files, String user);
    List<AdvBatchTask> listTasks(Map<String, Object> filters);
    AdvBatchTask getTask(java.math.BigInteger taskId);
    void updateSelection(java.math.BigInteger taskId, List<Map<String, Object>> selections);
    List<AdvBatchItem> previewItems(java.math.BigInteger taskId, Map<String, Object> filters);
    AdvBatchItem getItem(java.math.BigInteger itemId);
    void revalidateItem(java.math.BigInteger itemId, String field, String value);
    Map<String, Object> confirm(java.math.BigInteger taskId, String user);
    void cancel(java.math.BigInteger taskId, String user);
    Map<String, Object> report(java.math.BigInteger taskId);
    Map<String, Object> retryFailed(java.math.BigInteger taskId, String user);
    Map<String, Object> export(java.math.BigInteger taskId, String type);
}
