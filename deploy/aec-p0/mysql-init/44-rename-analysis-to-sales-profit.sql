-- 44 - 二级入口改名：产品分析 -> 销售利润（路径 /amazon/listing/analysisWide 不变）。
-- 背景：产品分析宽表页面更名为「销售利润」，菜单为运行时从 db_admin.t_sys_menu 动态读取，
--       存量库需 UPDATE name 才能生效；幂等可重复执行。
-- 坑位规避（沿用 39/43 脚本模式）：
--   1) 中文名用 UNHEX(正确 UTF-8 字节) 写入，规避二次编码乱码。
--      HEX('销售利润')=E99480E594AEE588A9E6B6A6；HEX('产品分析')=E4BAA7E59381E58886E69E90。
--   2) 用 path 定位而非仅 id（不同环境 id 1012211/1012213 已分叉），加 name 旧值条件保证只改未改过的行。
--   3) name 为唯一索引：若目标名「销售利润」已被占用则跳过，避免 duplicate key（正常库不会冲突）。
--   4) 全限定 db_admin. 前缀：migrate.sh 对多库执行本目录脚本，对其他库无该表时不影响。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_menu
   SET name = UNHEX('E99480E594AEE588A9E6B6A6'), gmt_modified = NOW()
 WHERE path = '/amazon/listing/analysisWide'
   AND name = UNHEX('E4BAA7E59381E58886E69E90')
   AND NOT EXISTS (
        SELECT 1 FROM (SELECT name AS n FROM db_admin.t_sys_menu) x
         WHERE x.n = UNHEX('E99480E594AEE588A9E6B6A6')
   );

-- 校验：确认按路径命中的入口名称与字节（应为 销售利润 / E99480E594AEE588A9E6B6A6）
SELECT id, name, HEX(name) AS name_hex, path
  FROM db_admin.t_sys_menu
 WHERE path = '/amazon/listing/analysisWide';
