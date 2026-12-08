package com.aec.amazon.adv.batch.service;
import java.util.List;
import java.util.Map;
import org.springframework.web.multipart.MultipartFile;
import com.aec.amazon.adv.batch.pojo.AdvBatchFile;
/** 文件上传与管理：多文件、文件夹、ZIP安全解压。 */
public interface IBatchFileService {
    /** 保存上传文件（含ZIP安全解压），返回文件记录列表 */
    List<AdvBatchFile> saveFiles(java.math.BigInteger taskId, MultipartFile[] files, String uploader);
    List<AdvBatchFile> listByTask(java.math.BigInteger taskId);
    /** 校验单个上传文件的类型与大小 */
    void validateUpload(MultipartFile file);
}
