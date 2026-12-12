# AEC 性能和稳定性报告（交付物 15）

> 基线：`main @ e402458b`　｜　2026-12-12　｜　依据：部署验收 + E2E 实测 + 发布包结构

## 一、服务稳定性

| 项 | 实测 |
|---|---|
| 业务服务 | 10/10 running（gateway/admin/erp/amazon/amazon-adv/finance/data/gen/quote/ai） |
| 部署后健康验收 | 通过 |
| systemd 开机自启 | 受控 migrations 管理，enable 失败显式阻断（上轮整改） |
| 服务 JVM 参数 | -Xms320m -Xmx640m G1GC，seata 关闭（prod profile） |

## 二、发布包性能结构

- fat jar 拆解为 `app-classes/` + `app-libs/`（硬链接去重）：lib条目2323、唯一434、硬链接1889、唯一体积270MB——减少重复加载与磁盘占用。
- 前端 gzip 产物：vendor 5988kb→gzip 1455kb、echarts 887kb→296kb、element-plus 924kb→284kb——传输压缩。

## 三、前端加载实测（E2E）

生产入口 https://aecob.com 首屏 HTTP 200，耗时约 0.24s（curl 实测）；Playwright 登录到 /home、6个核心菜单点击响应均在 0.6~0.7s。console error / page error / failed request 均为 0（见报告13实测）。

## 四、慢SQL与索引

- product_demand_forecasts：uk_sku_market(sku,marketplaceid)、idx_confidence、idx_low_base；
- t_profit_result_v2：calc_version 索引、sku/seller_account_id 索引；
- 订单汇总按 order_status 过滤走索引列。

## 五、已知限制与后续

- 图片 WebP/AVIF、懒加载、Brotli 等进一步优化未在本次强制项内，列为体验优化 backlog（不影响准确性与权限）。
- 次日数据刷新复核需跨天观察，列为上线观察待办（见报告17）。

## 六、结论

生产服务10/10稳定、健康检查通过、发布包结构优化、前端加载与菜单响应正常、无 console/page error。性能不构成上线阻断。
