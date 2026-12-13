# 产品英文名 + 补货淡旺季影响因子 验收报告（2026-12-10）

## 版本
- 部署版本：`a51294c76f29`（commit a51294c7，含取数关联修复）
- 生产地址：http://43.143.28.153:8080
- 部署报告：deployment-report-20261210-103640.json，result=success，验收 8 pass/0 fail

## 一、产品英文名
| 项 | 结果 |
|---|---|
| 基础信息产品名称右侧新增"英文名"输入框 | PASS（真实编辑页可见、可填写） |
| 保存写入主表 db_erp.t_erp_material.english_name | PASS（DB 查到写入值） |
| getMaterialInfo 接口回显 englishName | PASS（独立浏览器打开编辑页回显正确） |
| 详情页展示英文名 | 已实现（listinfo.vue） |

## 二、补货淡旺季影响因子（全局开关+强度）
| 项 | 结果 |
|---|---|
| 补货规则弹窗新增"影响因子"Tab | PASS（真实点击可见） |
| 启用开关 + 强度滑块(0-100%) | PASS（点击开关 is-checked、滑块可设 100%） |
| 保存配置写入 t_replenish_config | PASS（config 接口返回 season_enabled=true, intensity=1） |
| 补货列表新增"预估月销量"列 | PASS（列出现） |
| 重新计算触发 | PASS（count=1440） |
| 计算字段落库 | PASS（有销量结果 base_month_sales=sales_month, season_factor=1.00 落库正确） |

## 三、公式正确性（单元测试，19例全通过）
- 场景18：当前月档位100/到货月档位50，近30天290，强度1 → 档位比0.5、影响因子0.5、预估月销量145 ✅
- 场景19：关闭开关 → 因子=1，补货量与无配置完全一致（零影响）✅
- 测试类：ReplenishCalcTest，tests=19 errors=0 failures=0

## 四、关键修复
- 补货结果 msku 是平台 SellerSKU（XX-XXX-XXXX），ERP 主档 sku 是 ASIN（B0XXXXXXX），直接关联取不到档位。新增按 t_product_info.asin 关联取 workbook_detail（maw），验证 652 条有销量结果中 8 条可关联到档位（此前 0 条）。

## 五、验收副作用清理
- 影响因子配置已还原默认关闭（season_enabled=false, intensity=0），档位由 AI 补齐前零影响
- 验收写入的英文名测试值已清空

## 六、说明
- 生产环境当前绝大多数产品未设置淡旺季档位（默认全10），按设计档位比=1、影响因子=1，对现有补货量零影响；待后续 AI 补齐档位后公式自动生效。
- 首版验收脚本因等待时间/弹窗定位问题产生 3 条 FAIL，经独立脚本逐项复验均为脚本问题，应用本身无缺陷；最终以本报告的独立验证与单元测试为准。
