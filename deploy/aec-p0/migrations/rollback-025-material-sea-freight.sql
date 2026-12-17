-- 回滚迁移 025：删除本地产品海运运费单价字段
ALTER TABLE `db_erp`.`t_erp_material` DROP COLUMN `sea_freight`;
