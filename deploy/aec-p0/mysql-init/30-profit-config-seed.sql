-- 补齐系统默认利润计算方案（幂等）
-- 背景：生产 db_amazon.t_profitcfg / t_profitcfgcountry 为空，导致 getProfit 取不到方案 profitcfgid 而 NPE，
--       产品分析成本/毛利一直算不出来。findDefaultPlanIdByGroup 的 SQL 为
--       "where am.id=groupid OR pg.isSystem=true"，故补一条 isSystem=true 的系统方案即可全局复用。
-- 数据来源：init-config/mysql/数据/db_amazon/t_profitcfg.sql 与 t_profitcfgcountry.sql（系统预置，未改动费率）。
-- 说明：本库迁移在 db_admin/db_ai 连接上执行，故全部使用 db_amazon. 全限定名跨库写入；
--       靠 id 判重，重复执行不产生重复数据。

-- 1) 系统默认利润计算方案主表
INSERT INTO db_amazon.t_profitcfg
  (`id`, `shop_id`, `isSystem`, `name`, `sales_channel`, `sellerPlan`, `shipmentStyle`,
   `isDefault`, `opttime`, `createtime`, `operator`, `creator`, `isdelete`, `oldid`)
SELECT 26138972982277800, NULL, b'1', '系统默认利润计算方案', 'amz_fba', 'profession', 'manually',
       b'0', '2016-11-15 10:40:54', NULL, NULL, NULL, b'0', '89dffd39-babf-11e6-bab5-00e04c023f0e'
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfg WHERE id = 26138972982277800);

-- 2) 各国费率明细（profitid 均指向上面的系统方案）
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 17392024503510453313, 26138972982277800, 'MX', 40.00, 5000.00, 40.00, 1, 0.310, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, NULL, 'uk', NULL, 0.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 17392024503510453313);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 11988530290035918306, 26138972982277800, 'TR', 40.00, 5000.00, 40.00, 1, 0.310, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, NULL, 'uk', 'EFN', 0.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 11988530290035918306);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978690, 26138972982277800, 'IN', 40.00, 5000.00, 40.00, 1, 20.000, 25.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, NULL, 'uk', NULL, 0.00, 18.00, b'0', 0.0000, 18.00, 18.00, 31.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978690);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 4638381735658354638, 26138972982277800, 'NL', 40.00, 5000.00, 40.00, 1, 0.650, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, NULL, 'uk', 'EFN', 21.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 4638381735658354638);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978747, 26138972982277800, 'JP', 40.00, 5000.00, 40.00, NULL, 5.160, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, 'uncalculate', 0.00, 1, b'0', 'uk', NULL, 0.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978747);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 11988530289377171056, 26138972982277800, 'SE', 40.00, 5000.00, 40.00, 1, 20.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', 'EFN', 25.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 11988530289377171056);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 11988530289377170273, 26138972982277800, 'PL', 40.00, 5000.00, 40.00, 1, 2.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', 'EFN', 23.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 11988530289377170273);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 99229840883843378, 26138972982277800, 'SA', 25.00, 5000.00, 60.00, 1, 3.000, 1.00, 1.00, 0.00, 0.00, 0.00, 'uk_std', 0.00, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'de', 'EFN', 5.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 99229840883843378);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 99189297030105889, 26138972982277800, 'AE', 40.00, 5000.00, 40.00, 1, 2.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', NULL, 5.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 99189297030105889);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982979056, 26138972982277800, 'IT', 25.00, 5000.00, 25.00, 1, 26.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', 'EFN', 22.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982979056);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978588, 26138972982277800, 'ES', 25.00, 5000.00, 25.00, 1, 26.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', 'EFN', 21.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978588);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978736, 26138972982277800, 'DE', 25.00, 5000.00, 25.00, 1, 26.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, 0.00, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', 'EFN', 19.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978736);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978729, 26138972982277800, 'CA', 40.00, 5000.00, 40.00, 1, 20.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', NULL, 0.00, 13.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978729);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978721, 26138972982277800, 'AU', 40.00, 5000.00, 40.00, 1, 19.400, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', NULL, 0.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978721);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978707, 26138972982277800, 'UK', 25.00, 5000.00, 25.00, 1, 0.650, 0.00, 0.00, 0.00, 0.00, 0.00, 'uk_std', 0.00, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', 'EFN', 20.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978707);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978661, 26138972982277800, 'US', 40.00, 5000.00, 40.00, 1, 0.720, 0.00, 0.00, 0.00, 0.00, 0.00, 'us_std', 39.90, b'0', b'0', 0.00, 0.00, 'one', 0.00, 1, b'0', 'uk', NULL, 0.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978661);
INSERT INTO db_amazon.t_profitcfgcountry
  (`id`, `profitid`, `country`, `constantw`, `constantd`, `constantm`, `fba_month`, `storagefee`,
   `taxRate`, `lostRate`, `sellerRate`, `otherfee`, `costRate`, `logistics`, `subscriptionfee`,
   `prepservice`, `labelService`, `manualProcessing`, `unprepservice`, `invplacefee`, `promotion`,
   `amonth`, `hasAddedSite`, `warehouse_site`, `dispatch_type`, `vat_rate`, `fba_taxes`,
   `hasDeclaredValue`, `declared_value`, `gst_rate`, `selling_GSTRate`, `corporate_InRate`)
SELECT 26138972982978637, 26138972982277800, 'FR', 25.00, 5000.00, 25.00, 1, 26.000, 0.00, 0.00, 0.00, 0.00, 0.00, NULL, NULL, b'0', b'0', 0.00, 0.00, NULL, 0.00, 1, b'0', 'uk', 'EFN', 20.00, 0.00, b'0', 0.0000, 0.00, 0.00, 0.00
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_profitcfgcountry WHERE id = 26138972982978637);
