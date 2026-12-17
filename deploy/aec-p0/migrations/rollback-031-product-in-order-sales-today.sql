-- 回滚 030：删除 t_product_in_order.sales_today 列
ALTER TABLE `db_amazon`.`t_product_in_order` DROP COLUMN `sales_today`;
