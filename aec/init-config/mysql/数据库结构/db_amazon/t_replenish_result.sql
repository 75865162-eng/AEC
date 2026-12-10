-- --------------------------------------------------------
-- 补货建议计算结果表（定时批量计算写入，页面只查询）
-- 所有计算过程字段均落库，供详情抽屉追溯"为什么建议补这么多"。
-- 主键 (shopid, msku, marketplaceid)：同一产品+店铺+站点一条，重算覆盖，避免重复生成。
-- --------------------------------------------------------

CREATE TABLE IF NOT EXISTS `t_replenish_result` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `shopid` bigint unsigned NOT NULL COMMENT '店铺(公司)ID',
  `groupid` bigint unsigned DEFAULT NULL COMMENT '店铺分组ID',
  `msku` varchar(64) NOT NULL COMMENT '本地SKU',
  `sku` varchar(64) DEFAULT NULL COMMENT '平台SKU',
  `asin` char(20) DEFAULT NULL COMMENT 'ASIN',
  `marketplaceid` char(15) DEFAULT NULL COMMENT '站点',
  `image` varchar(500) DEFAULT NULL COMMENT '商品图片URL',
  `pname` varchar(300) DEFAULT NULL COMMENT '商品名称',
  `owner` varchar(100) DEFAULT NULL COMMENT '负责人',
  `product_status` varchar(50) DEFAULT NULL COMMENT '产品状态',

  -- ===== B 销售分析：原始销量(各周期) =====
  `sales_today` int DEFAULT 0 COMMENT '今日销量',
  `sales_seven` int DEFAULT 0 COMMENT '近7日销量(订单口径)',
  `sales_fifteen` int DEFAULT 0 COMMENT '近15日销量(订单口径)',
  `sales_month` int DEFAULT 0 COMMENT '近30日销量(订单口径)',
  `shipped_t7` int DEFAULT 0 COMMENT '近7日发货量(库存报告口径)',
  `shipped_t30` int DEFAULT 0 COMMENT '近30日发货量',
  `shipped_t60` int DEFAULT 0 COMMENT '近60日发货量',
  `shipped_t90` int DEFAULT 0 COMMENT '近90日发货量',
  `data_enough` bit(1) NOT NULL DEFAULT b'1' COMMENT '销量数据是否充足(新品/断货期标记false，不生成不可靠建议)',

  -- ===== 加权日均销量计算过程 =====
  `avg_sales` decimal(12,2) DEFAULT NULL COMMENT '加权日均销量(调用DaysalesFormula.getAvgSales)',
  `formula` varchar(500) DEFAULT NULL COMMENT '使用的日销量公式(可追溯)',
  `data_cutoff` datetime DEFAULT NULL COMMENT '销量数据统计截止时间',

  -- ===== 淡旺季影响因子（近30天为基准，到货月档位为目标）=====
  `base_month_sales` decimal(12,2) DEFAULT NULL COMMENT '基准月销量(近30天销量)，淡旺季计算基准',
  `current_month_tier` int DEFAULT NULL COMMENT '当前月档位(来自商品详情旺季权重矩阵)',
  `target_month_tier` int DEFAULT NULL COMMENT '到货月档位(来自商品详情旺季权重矩阵)',
  `season_intensity` decimal(5,2) DEFAULT NULL COMMENT '本次应用的影响强度(全局配置快照)',
  `season_factor` decimal(10,4) DEFAULT NULL COMMENT '淡旺季影响因子=1+(档位比-1)×强度；无档位数据=1',
  `forecast_month_sales` decimal(12,2) DEFAULT NULL COMMENT '到货月预估月销量=近30天销量×档位比',

  -- ===== C/E 库存分布(各仓分开，不重复相加) =====
  `fba_available` int DEFAULT 0 COMMENT 'FBA可售库存',
  `fba_reserved` int DEFAULT 0 COMMENT 'FBA预留库存',
  `fba_inbound_working` int DEFAULT 0 COMMENT 'FBA在途-发货中',
  `fba_inbound_shipped` int DEFAULT 0 COMMENT 'FBA在途-已发货',
  `fba_inbound_received` int DEFAULT 0 COMMENT 'FBA在途-接收中',
  `oversea_qty` int DEFAULT 0 COMMENT '海外仓可用库存',
  `oversea_to_fba_qty` int DEFAULT 0 COMMENT '海外仓->FBA在途',
  `domestic_qty` int DEFAULT 0 COMMENT '国内仓可用库存',
  `domestic_locked_qty` int DEFAULT 0 COMMENT '国内仓锁定库存',
  `purchase_onway` int DEFAULT 0 COMMENT '采购在途数量(已审核未入库)',
  `purchase_undelivered` int DEFAULT 0 COMMENT '采购未交货数量',

  -- ===== F 库存分析 =====
  `available_for_sale` int DEFAULT 0 COMMENT '当前可用于销售的库存(FBA可售，口径明确)',
  `inventory_position` int DEFAULT 0 COMMENT '库存位置=可用销售库存+确认有效在途-已占用',
  `cover_days` decimal(12,1) DEFAULT NULL COMMENT '库存覆盖天数=库存位置/加权日均',
  `lead_days` int DEFAULT NULL COMMENT '补货总周期(按实际物流路径，不叠加)',
  `lead_detail` varchar(500) DEFAULT NULL COMMENT '补货周期分解(JSON：采购/国内处理/头程/海外仓/FBA接收)',
  `route_type` tinyint DEFAULT NULL COMMENT '物流路径：1国内直发FBA 2海外仓中转',
  `stockout_date` date DEFAULT NULL COMMENT '预计断货日期',
  `arrive_date` date DEFAULT NULL COMMENT '预计补货到达日期',

  -- ===== G 补货建议 =====
  `target_stock` int DEFAULT NULL COMMENT '目标库存=加权日均*(总周期+目标覆盖天数)',
  `suggest_qty` int DEFAULT NULL COMMENT '建议补货量=MAX(0,目标库存-库存位置)',
  `moq` int DEFAULT 1 COMMENT '本次应用的最小起订量',
  `pack_size` int DEFAULT 1 COMMENT '本次应用的包装倍数',
  `final_qty` int DEFAULT NULL COMMENT '按MOQ/包装倍数取整后的最终建议量',
  `suggest_purchase_date` date DEFAULT NULL COMMENT '建议采购日期',
  `suggest_ship_date` date DEFAULT NULL COMMENT '建议发货日期',
  `suggest_arrive_date` date DEFAULT NULL COMMENT '建议最晚到货日期(需在断货前到货)',
  `suggest_channel` varchar(100) DEFAULT NULL COMMENT '建议补货渠道',
  `stockout_status` varchar(30) DEFAULT NULL COMMENT '断货状态：已断货/即将断货/补货时间不足/正常/库存过高/无法预测/数据异常',
  `priority` varchar(20) DEFAULT NULL COMMENT '补货优先级：紧急/高/中/低/无需补货',
  `reason` varchar(500) DEFAULT NULL COMMENT '补货原因(可追溯说明)',

  -- ===== 追溯与状态 =====
  `rule_id` bigint DEFAULT NULL COMMENT '本次应用的补货规则ID',
  `rule_version_id` bigint DEFAULT NULL COMMENT '本次应用的规则版本ID',
  `plan_status` varchar(30) DEFAULT NULL COMMENT '补货计划状态：待处理/已加入计划/待采购/采购中/待发货/运输中/部分到货/已完成/已取消',
  `calc_time` datetime DEFAULT NULL COMMENT '本次计算时间',
  `createdate` datetime DEFAULT NULL COMMENT '首次生成时间',
  `opttime` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_product` (`shopid`, `msku`, `marketplaceid`),
  KEY `idx_shop_status` (`shopid`, `plan_status`),
  KEY `idx_priority` (`shopid`, `priority`, `stockout_date`),
  KEY `idx_cover` (`cover_days`),
  KEY `idx_calc_time` (`calc_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='补货建议计算结果(可追溯)';
