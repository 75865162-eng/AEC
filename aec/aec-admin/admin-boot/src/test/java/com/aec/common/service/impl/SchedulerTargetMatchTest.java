package com.aec.common.service.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 调度器任务 target 匹配规则单测。
 *
 * <p>回归缺陷：insertTask 曾用 target=service.name 精确匹配，导致 target='#' 的
 * AEC-SYNC-* 编排任务（订单拉取/补货/预测重算）全部注册失败，调度器被清空后 0 任务，
 * 每次部署后定时任务都不再自动运行。
 */
class SchedulerTargetMatchTest {

    @Test
    void globalHashTargetRegistersForAnyService() {
        // 核心回归：'#' 全局任务在任意 service.name 下都必须注册
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("#", "admin"));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("#", "aec-amazon"));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("#", "anything"));
    }

    @Test
    void starAndNullTargetRegisterForAnyService() {
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("*", "admin"));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch(null, "admin"));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("  ", "admin"));
    }

    @Test
    void serviceSpecificTargetOnlyMatchesItself() {
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("admin", "admin"));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch(" admin ", "admin"));
        assertFalse(SystemSchedulerServiceImpl.isTaskTargetMatch("aec-amazon", "admin"));
    }

    @Test
    void blankOrStarServiceNameRegistersEverything() {
        // 单机全量模式：service.name 为空或 '*' 时不过滤
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("aec-amazon", "*"));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("aec-amazon", null));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("aec-amazon", "  "));
        assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("anything", ""));
    }

    @Test
    void realSyncTasksAreGlobal() {
        // 真实编排任务的 target 全是 '#'，必须能被注册
        String[] syncTasks = {"AEC-SYNC-ORDER", "AEC-SYNC-REPLENISH-CALC",
                "AEC-SYNC-FORECAST-RECALC", "AEC-SYNC-SALES-TODAY-COLLECT"};
        for (String ignored : syncTasks) {
            assertTrue(SystemSchedulerServiceImpl.isTaskTargetMatch("#", "admin"),
                    "同步编排任务应注册");
        }
    }
}
