package com.aec.amazon.report.util;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.regex.Pattern;

/**
 * 报告行过滤 Reader：在报告解析公共入口统一丢弃「SKU 以 amzn.gr. 开头」的数据行。
 *
 * 背景：amazon.gr（希腊站）生成的一批虚拟物流 SKU（形如 amzn.gr.XXXX），
 * 早已不在卖家 listing/pricing 中存在，属于历史残留的残缺商品数据。
 * 这类 SKU 会随官方报告（库存/订单/财务/FBA 费用等）再次拉回并被入库，
 * 造成「删了又回来」。故在数据入库最上游的报告读取层统一过滤，
 * 一处覆盖所有基于 readLine() 的报告解析器（39+ 个）。
 *
 * 判定口径（保守，避免误伤）：仅当某一「字段值」以 amzn.gr. 开头时才跳过整行；
 * 字段以 TSV(\t) 或 CSV(,) 分隔，允许前置空白与引号。普通文本中偶然出现 amzn.gr
 * 字样（如描述、邮箱域名）不会命中，因为不构成字段起始。
 *
 * 注意：header 行不含以 amzn.gr. 开头的字段值，天然不会被过滤，无需特判。
 */
public class SkuFilteringBufferedReader extends BufferedReader {

    /** 字段起始处(行首或分隔符后)出现 amzn.gr. 即视为需过滤的 SKU 字段。 */
    private static final Pattern AMZN_GR_SKU_FIELD = Pattern.compile(
            "(^|[\t,])\\s*\"?amzn\\.gr\\.", Pattern.CASE_INSENSITIVE);

    private long skippedLines = 0;

    public SkuFilteringBufferedReader(Reader in) {
        super(in);
    }

    /** 供单测/外部判断某行是否应被过滤。 */
    public static boolean shouldSkip(String line) {
        if (line == null) {
            return false;
        }
        return AMZN_GR_SKU_FIELD.matcher(line).find();
    }

    @Override
    public String readLine() throws IOException {
        String line;
        while ((line = super.readLine()) != null) {
            if (shouldSkip(line)) {
                skippedLines++;
                continue;
            }
            return line;
        }
        return null;
    }

    /** 本次读取累计跳过的 amzn.gr. 数据行数（便于日志/观测）。 */
    public long getSkippedLines() {
        return skippedLines;
    }
}
