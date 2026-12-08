package com.aec.amazon.adv.batch.service;
import java.util.List;
import java.util.Map;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.pojo.AdvBatchFile;
/** Excel解析：多文件、多Sheet、中英文表头、保留原始行号。 */
public interface IExcelImportService {
    /** 解析单个文件所有Sheet为标准化行；返回sheet->行数统计 */
    List<RawRow> parseFile(AdvBatchFile file, Map<String, String> headerMap);
    /** 识别表头行（支持非首行表头） */
    Map<String, String> detectHeaders(AdvBatchFile file);
}
