-- 39 - 二级入口改名：产品管理 -> 本地产品（路径 /erp/product/localproduct 不变）。
-- 菜单运行时从 db_admin.t_sys_menu 动态读取，存量库需 UPDATE name 才能生效；幂等可重复执行。
-- 坑位规避（沿用既有脚本模式）：
--   1) 中文名用 UNHEX(正确 UTF-8 字节) 写入，规避二次编码乱码。
--      HEX('本地产品')=E69CACE59CB0E4BAA7E59381，HEX('产品管理')=E4BAA7E59381E7AEA1E79086。
--   2) 用 path 定位而非仅 id，避免不同环境 id 漂移导致改错菜单；加 name 旧值条件保证只改未改过的行。
--   3) 全限定 db_admin. 前缀：migrate.sh 会对多个库执行本目录脚本，对其他库无该表时不影响。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_menu
   SET name = UNHEX('E69CACE59CB0E4BAA7E59381')
 WHERE path = '/erp/product/localproduct'
   AND name = UNHEX('E4BAA7E59381E7AEA1E79086');

-- 校验：确认改后名称与字节正确
SELECT id, name, HEX(name) AS name_hex, path
  FROM db_admin.t_sys_menu
 WHERE path = '/erp/product/localproduct';
