# AEC 权限与安全验收报告（交付物 14）

> 基线：`main @ e402458b`　｜　2026-12-12　｜　依据：验收脚本 + API 实测 + 代码核查

## 一、登录与会话

- 生产验收 `api_login` PASS（取得 session）；E2E 真实浏览器登录 PASS。
- 会话通过 jsessionid + localStorage（logintype/logintime）维持，刷新后登录态保持（历史 auth-stability 验收覆盖正常/错误密码/空账号/空密码/不存在账号五种场景）。

## 二、菜单/路由权限

- 生产验收 `api_menu` PASS：路由节点=114（管理员可见）。
- `permission` PASS：管理员可见路由节点=114（收敛基线173），说明菜单按权限收敛。
- 后端 `/admin/api/v1/menus/route` 按账号权限返回，非仅前端隐藏菜单。

## 三、租户/站点/账号隔离

- `t_profit_result_v2`/`product_demand_forecasts` 均含 seller_account_id、marketplaceid/shop_id 维度。
- 利润查询 API 支持 sku/marketplace/period 过滤；AggregateMarginEngine 按 marketplace+currency 分组，禁止跨站点/跨币种串数据（D3）。
- 数据库唯一键 uk_sku_market(sku, marketplaceid) 保证站点维度唯一。

## 四、影子决策安全

- P4 恒 shadow=true，影子任务仅 dryRun（ShadowRecalcEngineTest 4/4）；不自动修改真实广告/采购/库存/价格。

## 五、密钥与敏感信息

- 发布包 manifest contains_secrets=false；部署包不含密钥。
- SSH/PAT 凭据仅在会话内临时使用，收尾清理。

## 六、结论

权限按后端路由节点收敛、租户/站点/账号三维隔离、影子决策不自动执行、发布包无敏感信息。生产验收 permission/api_menu/api_login 均 PASS。

> 说明：用户仅授权管理员账号(1)做验收，未授权普通运营/不同站点权限账号，故"多角色越权尝试"未在本轮实测；此项列为已知限制，需后续补充多角色账号验证。
