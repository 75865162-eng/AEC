-- DHC 问题工作台跳转对齐：补货菜单已改为“补货建议”(/amazon/sales/replenish)，
-- 原 /amazon/sales/replenish3 为隐藏菜单路由，首页跳转无法菜单联动/定位。
SET NAMES utf8mb4;
UPDATE db_amazon.t_dq_rule SET repair_route = '/amazon/sales/replenish' WHERE repair_route = '/amazon/sales/replenish3';
UPDATE db_amazon.t_dq_issue SET repair_route = '/amazon/sales/replenish' WHERE repair_route = '/amazon/sales/replenish3';
SELECT '=== DQ replenish route aligned ===' AS result;
