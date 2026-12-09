-- 工具菜单收敛 + AI问答融合 + 配置入口迁移
-- 生成 2026-12-09；幂等，可重复执行。
-- 1) 删除（隐藏）三个无链路菜单入口：文件资源/团队公告/销量统计，仅改 visible，页面/组件文件保留；
-- 2) AI问答(1012172) 指向新的双Tab壳页 /sys/ai/assistant，隐藏旧的 AEC AI问答(1012212) 独立入口；
-- 3) AI模型配置(1012210)、MCP服务配置(1012211) 从"工具"移到一级菜单"设置"(87)。
SET NAMES utf8mb4;

-- 1) 隐藏三个无链路菜单入口（id 精确匹配，重复执行自动跳过）
UPDATE db_admin.t_sys_menu SET visible=0, gmt_modified=NOW()
 WHERE id IN (1012197,1012173,1012209) AND visible=1;

-- 2a) AI问答指向双Tab壳页（path/component 未切换时才更新，避免重复改）
UPDATE db_admin.t_sys_menu
   SET path='/sys/ai/assistant', component='sys/ai/assistant/index', gmt_modified=NOW()
 WHERE id=1012172 AND (path <> '/sys/ai/assistant' OR component <> 'sys/ai/assistant/index');

-- 2b) 隐藏旧的 AEC AI问答独立入口（已融合进壳页第二个 Tab）
UPDATE db_admin.t_sys_menu SET visible=0, gmt_modified=NOW()
 WHERE id=1012212 AND visible=1;

-- 3) 两个配置入口移到"设置"(87)，parent_id 未变时才更新
UPDATE db_admin.t_sys_menu SET parent_id=87, gmt_modified=NOW()
 WHERE id IN (1012210,1012211) AND parent_id <> 87;
