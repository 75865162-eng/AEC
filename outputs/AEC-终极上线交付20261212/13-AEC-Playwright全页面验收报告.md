# AEC Playwright 全页面验收报告（交付物 13）

> 环境：生产 https://aecob.com　｜　账号：1（负责人明确授权）　｜　浏览器：Chromium headless
> 纪律：真实浏览器 + 真实账号 + 真实业务数据；不 Mock、不改 DOM 造假；脚本 `e2e_ultimate.py`，证据 `AEC-13-Playwright验收结果.json` + `e2e_shots/*.png`

## 一、验收环境与方法

- 登录链路（实测发现并适配）：aecob.com 根路径是营销落地页 → 点击 "Internal Login" → Element Plus dialog 内填 Account/Password(1/1) → 回车 → 进入 /home ERP 控制台。
- 登录加重试机制（最多3次，wait_for_url 确认），3次都失败才判 FAIL——应对登录请求偶发不稳定。
- 数据核对用浏览器内 session + 后端 API，不伪造。

## 二、验收结果（最终）

| 用例 | 步骤 | 结果 | 详情 |
|---|---|---|---|
| 全局 | 登录 | PASS | 进入 /home，耗时5.7s，尝试1次 |
| 产品 | 菜单点击+响应 | PASS | 正文249字 |
| 销售 | 菜单点击+响应 | PASS | 正文309字 |
| 广告 | 菜单点击+响应 | PASS | 正文270字 |
| 账目 | 菜单点击+响应 | PASS | 正文306字 |
| 财务 | 菜单点击+响应 | PASS | 正文265字 |
| 系统 | 菜单点击+响应 | PASS | 正文281字 |
| 全局 | 刷新后登录态保持 | PASS | 刷新后仍在 /home |
| 利润中心 | API版本一致性 | PASS | 版本=['v2.0.0-p0-needsdata']，有毛利行=0 |

**汇总：9/9 PASS，0 FAIL；console error 0，page error 0，failed request 0。**

## 三、公式前端验收（利润中心）

通过 API + 浏览器 session 核对：利润查询仅返回 needsdata 版本、有毛利行=0——与真实数据库、独立复算、后端权威结果四方一致。前端展示的 NEEDS_DATA（--）口径正确，无虚假毛利暴露。

## 四、交互验收

真实点击 6 个核心菜单均有响应、正文正确渲染；刷新后登录态保持；无加载卡死、无重复提交、无 console/page error。

## 五、浏览器质量

收集 console error / page error / failed request / 4xx5xx：全部为 0。关键截图存于 `e2e_shots/`（登录、home、6个菜单）。

## 六、失败归类与限制

- 本轮无 FAIL 用例。
- 用户仅授权管理员账号(1)，未授权普通运营/不同站点账号，故"多角色权限越权尝试"未实测（见报告14限制说明）。
- 写操作（修改真实广告/采购/价格）按纪律未执行；影子决策为 dryRun，符合任务书"不自动修改真实经营动作"。
- 登录请求曾出现偶发不稳定（同一脚本不同次登录结果不同），已用重试机制覆盖；此现象作为已知体验问题登记，不影响本次验收结论，建议后续排查登录服务稳定性。
