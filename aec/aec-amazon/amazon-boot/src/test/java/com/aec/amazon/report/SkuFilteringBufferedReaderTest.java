package com.aec.amazon.report;

import com.aec.amazon.report.util.SkuFilteringBufferedReader;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * amzn.gr. SKU 报告行过滤单测。
 */
class SkuFilteringBufferedReaderTest {

    @Test
    void shouldSkip_whenSkuFieldStartsWithAmznGr() {
        // TSV: 第一列 SKU 以 amzn.gr. 开头
        assertTrue(SkuFilteringBufferedReader.shouldSkip("amzn.gr.0M-WH51-2QYA\t12\tUS"));
        // SKU 在第二列
        assertTrue(SkuFilteringBufferedReader.shouldSkip("2026-01-01\t amzn.gr.XYZ-123 \t5"));
        // CSV 分隔
        assertTrue(SkuFilteringBufferedReader.shouldSkip("order1,\"amzn.gr.1U-0DPF\",9"));
        // 大小写不敏感
        assertTrue(SkuFilteringBufferedReader.shouldSkip("AMZN.GR.abc\t1"));
    }

    @Test
    void shouldNotSkip_normalSkuAndTextMentioningAmznGr() {
        // 正常 SKU
        assertFalse(SkuFilteringBufferedReader.shouldSkip("1U-0DPF-HD9X\t12\tUS"));
        // header 行
        assertFalse(SkuFilteringBufferedReader.shouldSkip("sku\tquantity\tmarketplace"));
        // 描述文本中出现 amzn.gr 字样但不构成字段起始 —— 不误伤
        assertFalse(SkuFilteringBufferedReader.shouldSkip("SKU1\t备注：见 amzn.gr 文档"));
        assertFalse(SkuFilteringBufferedReader.shouldSkip("SKU2\tsupport@amzn.gr.com"));
        // 字段中包含但非开头 —— 不误伤
        assertFalse(SkuFilteringBufferedReader.shouldSkip("prefix-amzn.gr.suffix\t1"));
        assertFalse(SkuFilteringBufferedReader.shouldSkip(null));
    }

    @Test
    void readLine_skipsOnlyAmznGrRows() throws Exception {
        String tsv = String.join("\n",
                "sku\tqty\tmarket",                       // header
                "1U-0DPF-HD9X\t3\tUS",                    // keep
                "amzn.gr.0M-WH51-2QYA\t2\tUS",            // skip
                "B8-R2KJ-DIAR\t7\tUS",                    // keep
                "x\tamzn.gr.V3-ABC\t1",                   // skip (SKU in middle col)
                "") ;
        SkuFilteringBufferedReader filtered =
                new SkuFilteringBufferedReader(new StringReader(tsv));
        List<String> out = new ArrayList<>();
        String line;
        while ((line = filtered.readLine()) != null) {
            out.add(line);
        }
        assertEquals(3, out.size(), "应保留 header + 2 条正常行");
        assertEquals("sku\tqty\tmarket", out.get(0));
        assertEquals("1U-0DPF-HD9X\t3\tUS", out.get(1));
        assertEquals("B8-R2KJ-DIAR\t7\tUS", out.get(2));
        assertEquals(2, filtered.getSkippedLines(), "应记录跳过 2 行");
    }

    @Test
    void readLine_emptyAndAllFiltered() throws Exception {
        SkuFilteringBufferedReader empty = new SkuFilteringBufferedReader(new StringReader(""));
        assertNull(empty.readLine());

        SkuFilteringBufferedReader all = new SkuFilteringBufferedReader(
                new StringReader("amzn.gr.A\t1\namzn.gr.B\t2"));
        assertNull(all.readLine(), "全部命中时应返回 null");
        assertEquals(2, all.getSkippedLines());
    }
}
