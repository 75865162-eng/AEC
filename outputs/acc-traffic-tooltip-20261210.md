# 验收报告：产品分析公式表头问号 + 流量Sessions/PV回填修复

- 时间：2026-12-10 14:15 GMT+8
- commit：bbd86330493e（已 commit/push）
- 部署版本：/opt/aec/releases/bbd86330493e，result=success，验收 8 pass/0 fail，10 服务 running
- 部署报告：/opt/aec/logs/deployment-report-20261210-140834.json

## 一、公式表头问号提示（前端）
Playwright 前台真实点击验收（/amazon/listing/analysisWide）：
- 问号图标渲染：PASS，count=28
- 悬停显示公式 tooltip：PASS，文案种类 26
- Sessions/PV 含结算延迟说明：PASS
- 无真实前端 JS 异常：PASS（4 pass/0 fail）

覆盖列：销量7/15/30、订单量、日均销量、Sessions、PV、转化率、BuyBox、广告曝光/点击/CTR/花费/CPC/销售额/ACoS、毛利润/毛利率/平均毛利、FBA可售/可用/在途、可售天数、建议补货量、库龄分段、负面星级影响、30日退货。口径与后端 selectAnalysisWideList SQL 一致。

## 二、Sessions/PV 全 0 根因与修复
根因：亚马逊 GET_SALES_AND_TRAFFIC_REPORT 的流量字段（Sessions/PageViews/BuyBox）有 72h+ 结算延迟。原调度每天 T+1（5:35 拉昨天）拿到未结算占位 0（销量/订单正常）。11-30 起宽表近7天窗口 [today-9,today-2) 全落零区 → 前端全 0。已确认源表字面 0（非 NULL）、解析字段未改、修复提交均在位，属上游数据问题非代码 bug。

修复（代码）：
- 新增 requestTrafficLookback()：每天重拉 T-3/T-7 已结算日期，走现有 refresh→process→download→summary 链路，downloadRefresh 先删同 byday 行再落库（幂等覆盖占位 0）。
- 新增 requestTrafficBackfill(start,end)：一次性历史回填（上限60天）。
- 新增 Quartz 任务 290 AEC-SYNC-REQ-TRAFFIC-LOOKBACK，每天 5:50 执行（迁移 37-traffic-lookback-schedule.sql 已 APPLY）。

执行：已触发端点生效验证（200）；已触发历史回填 11-30~12-07（按限流逐日间隔发起）。报表生成为亚马逊异步过程，需等 REFRESH/PROCESS/DOWNLOAD/SUMMARY 链路跑完后流量值回填到宽表。

## 三、剩余说明
- backfill/lookback 只重拉已结算日期；T-1/T-2 未结算仍为 0，属亚马逊结算延迟，T-3 回看任务会逐步覆盖。
- 若个别日期回填后仍为 0，多为该站点当时确实无流量或报表方未回填，非系统故障。
