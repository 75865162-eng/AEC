package com.aec.amazon.dq.gate;

import com.aec.amazon.dq.mapper.DqIssueMapper;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * P0-6 数据质量中心（DHC）→ P4 Agent 三态数据闸门。
 *
 * <p>职责：把监测中心未闭环的数据质量问题，按关联对象（sku + marketplace）注入决策上下文，使
 * P0 问题 → BLOCKED、P1 问题 → NEEDS_REVIEW。仅关联对象命中，不扩大到全站；闸门是只读投影，
 * 不修改任何业务数据或问题状态。</p>
 *
 * <p>性能：{@link #loadGateIndex()} 一次性加载全部未闭环问题并按对象聚合，供每日批量决策复用，
 * 避免逐 SKU 查询（N+1）。当监测中心无问题时返回空索引，所有决策保持既有影子行为（向后兼容）。</p>
 *
 * <p>安全：聚合按 sku|marketplace 精确匹配；marketplace 为空的问题按 sku 维度匹配，
 * 严格限定在关联对象，杜绝一条商品异常扩大到整站。</p>
 */
@Component
public class DqAgentGate {

    /** 单个决策对象命中数据质量问题后的闸门结论。 */
    public static class GateVerdict {
        private final int openP0;
        private final int openP1;
        private final String evidence;

        public GateVerdict(int openP0, int openP1, String evidence) {
            this.openP0 = openP0;
            this.openP1 = openP1;
            this.evidence = evidence;
        }

        public int getOpenP0() { return openP0; }
        public int getOpenP1() { return openP1; }
        public String getEvidence() { return evidence; }
    }

    @Resource
    private DqIssueMapper issueMapper;

    /**
     * 加载并按对象聚合并发闸门索引。
     *
     * @return key=sku|marketplace（空 marketplace 用 sku 单独键），value=闸门结论；
     *         无未闭环问题时返回空 Map。
     */
    public Map<String, GateVerdict> loadGateIndex() {
        List<Map<String, Object>> rows = issueMapper.queryOpenIssuesForGate();
        if (rows == null || rows.isEmpty()) return new HashMap<>();

        // 先按 sku 维度聚合（不区分站点），再单独记录 sku|marketplace 精确键
        Map<String, int[]> skuCount = new LinkedHashMap<>(); // sku -> [p0, p1]
        Map<String, StringBuilder> skuEvidence = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String sku = str(row.get("sku"));
            if (sku.isEmpty()) continue;
            String sev = str(row.get("severity"));
            boolean p0 = "P0".equals(sev);
            boolean p1 = "P1".equals(sev);
            if (!p0 && !p1) continue; // P2/P3 不影响决策三态
            int[] c = skuCount.computeIfAbsent(sku, k -> new int[2]);
            if (p0) c[0]++; else c[1]++;
            String ev = str(row.get("rule_code")) + "@" + str(row.get("issue_key"));
            skuEvidence.computeIfAbsent(sku, k -> new StringBuilder())
                    .append(ev.length() > 120 ? ev.substring(0, 120) : ev).append("; ");
        }

        Map<String, GateVerdict> idx = new HashMap<>();
        for (Map.Entry<String, int[]> e : skuCount.entrySet()) {
            int[] c = e.getValue();
            String evidence = skuEvidence.get(e.getKey()).toString();
            // sku 级键：marketplace 为空的问题也能命中该 sku
            idx.put(e.getKey(), new GateVerdict(c[0], c[1], evidence));
        }
        // 站点精确键：同样结论，供带站点的决策精确匹配（sku 级键为兜底）
        for (Map<String, Object> row : rows) {
            String sku = str(row.get("sku"));
            String mk = str(row.get("marketplace"));
            int[] c = skuCount.get(sku);
            if (c == null || mk.isEmpty()) continue;
            idx.put(sku + "|" + mk, new GateVerdict(c[0], c[1], skuEvidence.get(sku).toString()));
        }
        return idx;
    }

    /** 按精确键(sku|marketplace)优先、sku 键兜底查询闸门结论；无命中返回 null（不触发门禁）。 */
    public GateVerdict find(Map<String, GateVerdict> index, String sku, String marketplace) {
        if (index == null || index.isEmpty() || sku == null || sku.isEmpty()) return null;
        GateVerdict exact = index.get(sku + "|" + (marketplace == null ? "" : marketplace));
        if (exact != null) return exact;
        return index.get(sku);
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
}
