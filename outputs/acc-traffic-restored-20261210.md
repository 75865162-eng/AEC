# 验收报告：产品分析 Sessions/PV 数据恢复（回填链路收尾）

- 时间：2026-12-10 约 14:55 GMT+8
- 关联提交：bbd86330493e（lookback + backfill + 公式表头问号，已 commit/push）
- 部署版本：/opt/aec/releases/bbd86330493e（已部署）
- 性质：**数据链路收尾验证与手动补触发，未改动代码、未重新部署**

## 一、结论
产品分析页 Sessions / PV 数据已完全恢复，前台真实浏览器验收 5 pass / 0 fail。

## 二、诊断过程（为什么回填后一度仍全 0）
回填报表请求虽已 success 并生成下载文档，但数据落到页面需经过 4 步异步链路，收尾阶段发现两处时序问题：

1. **download 未及时刷主表**：12-02 真实流量（Sessions 2085 / PV 2815）在 14:25 写入 `t_amz_product_pageviews_download`，但 `TRAFFIC-DOWNLOAD` 调度为每小时 20/50 分，14:20 早于写入。手动触发 `/amzProductPageviews/refreshDownload` 后，download 表数据刷入主表（downloadRefresh 先删同 byday 行再 insert ignore，幂等）。
2. **summary 与 download 竞态**：`refreshSummary` 依赖主表数据聚合出 `t_product_in_ses.session_day7`。首次在 download 完成后立即触发 summary，与异步线程存在竞态，读到旧主表导致 session 仍为 0。基于已恢复的主表**重新触发一次 refreshSummary** 后，session 正确写入（如 ASIN B07YWM7CDS 的 session_day7 从 0 → 444）。

期间 12-04 有 3 条 TRAFFIC pending 报表，经核对 `selectNeedTreatOrderReport` 只查订单报表（GET_FLAT_FILE_ALL_ORDERS），不阻塞流量 download；该 pending 非阻塞因素。

## 三、恢复结果（数据库口径）
| 指标 | 恢复前 | 恢复后 |
|---|---|---|
| 主表窗口 sessions (today-9 ~ today-2) | 全 0 | 4280 |
| 主表窗口 PV | 全 0 | 5775 |
| t_product_in_ses session_day7>0 行数 | 88 | 294 |
| t_product_in_ses session 合计 | 4620 | 16547 |

明细示例：12-02 美国站 Sessions=2085 / PV=2815（54 行），12-06 加拿大站 Sessions=28 / PV=36。

## 四、前台验收（Playwright 真实浏览器，注入登录 session）
- API wideList 有数据：PASS（total=477，pageRecs=50，code=200）
- sessions>0 行存在：PASS（41 行，max=444）
- pv>0 行存在：PASS（46 行，max=1238）
- 页面表格已渲染：PASS（len=23371）
- 无前端 JS 异常：PASS
- 结果：5 pass / 0 fail

## 五、剩余风险与说明
- 生产调度时序：REQ 5:35 → LOOKBACK 5:50 → DOWNLOAD 每 20/50 分 → SUMMARY 7:50。回看报表若 process 延迟到 7:50 之后才落主表，当日 summary 仍可能读到旧值（与本次竞态同源）。当前回填已完成后手动补跑 summary 修复；后续若偶发个别日期 session 暂为 0，下一日 summary 会重算覆盖。
- T-1/T-2 未结算日期仍为 0，属亚马逊流量 72h+ 结算延迟，非系统故障；T-3 回看任务会持续覆盖。
- 本次仅手动触发既有端点恢复数据，无新增代码、无 commit/push、无重新部署。
