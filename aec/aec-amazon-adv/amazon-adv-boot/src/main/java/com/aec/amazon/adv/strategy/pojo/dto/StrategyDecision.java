package com.aec.amazon.adv.strategy.pojo.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * P2 决策输出：三态 + 四层决策链 + 建议动作 + Draft 草稿行 + 冲突。
 */
@Data
public class StrategyDecision {
    private String sku;
    private String asin;
    private String marketplaceid;

    /** 三态：EXECUTABLE_DRAFT / NEEDS_REVIEW / BLOCKED */
    private String decisionState;
    /** 决策摘要（完整经营决策语句，不是单点竞价） */
    private String summary;

    // ===== 四层决策链 =====
    private String l1Product;     // 产品级：阶段/加速或控广告/补货或停采
    private String l2Campaign;    // Campaign级：预算调整方向
    private String l3Keyword;     // 关键词级：提/降/停/观察/保护
    private String l4Inventory;   // 库存级：断货/到货/减采购

    // ===== 策略矩阵解析结果 =====
    private String adGoal;        // 广告目标
    private String bidStrategy;   // 竞价策略
    private String budgetStrategy;// 预算策略

    // ===== 漏斗诊断 =====
    private String funnelDiagnosis;
    private String funnelAction;

    /** 跨层冲突（如 L1扩量 vs L4断货），空=无冲突 */
    private List<String> conflicts = new ArrayList<>();

    /** Draft 草稿动作行（state/bid 互斥，P 列备注）——不直接写亚马逊 */
    private List<DraftAction> draftActions = new ArrayList<>();

    private String reason;        // 决策依据/拒绝原因
    private String ruleVersion;

    @Data
    public static class DraftAction {
        private String sku;
        private String campaignName;
        private String adGroupName;
        private String keyword;
        private String matchType;
        /** state=enabled/paused 或 bid=具体竞价，二选一（互斥） */
        private String state;
        private String bid;
        /** P列备注：为何这样改 */
        private String remark;
    }
}
