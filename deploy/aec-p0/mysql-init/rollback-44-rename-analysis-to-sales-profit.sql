-- 回退 44：二级入口改名 销售利润 -> 产品分析（路径不变）。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_menu
   SET name = UNHEX('E4BAA7E59381E58886E69E90'), gmt_modified = NOW()
 WHERE path = '/amazon/listing/analysisWide'
   AND name = UNHEX('E99480E594AEE588A9E6B6A6')
   AND NOT EXISTS (
        SELECT 1 FROM (SELECT name AS n FROM db_admin.t_sys_menu) x
         WHERE x.n = UNHEX('E4BAA7E59381E58886E69E90')
   );

SELECT id, name, HEX(name) AS name_hex, path
  FROM db_admin.t_sys_menu
 WHERE path = '/amazon/listing/analysisWide';
