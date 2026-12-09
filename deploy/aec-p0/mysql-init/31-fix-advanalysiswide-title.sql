-- 修复产品分析宽表列配置标题 t_sys_query_field.title 的 UTF-8→CP1252 二次编码乱码（生产实测 46 行）
-- 根因：advanalysiswide 字段注册走 init-config 数据目录导入，未走 utf8mb4 迁移通道；
--       源头两份注册 SQL 已改为 CONVERT(UNHEX(...) USING utf8mb4) 字节固化（字符集无关），本脚本偿还存量。
-- 幂等：每条 UPDATE 带 HEX(title)=乱码字节 条件，转正后 HEX 变化，重复执行自动跳过；
--       只改 title 列，不动 width/findex/sortable，不影响用户已保存的列显隐/排序。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E59BBEE78987') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='image' AND HEX(title)='C3A5E280BAC2BEC3A7E280B0E280A1';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E59586E59381E5908DE7A7B0') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='name' AND HEX(title)='C3A5E280A2E280A0C3A5E2809CC281C3A5C290C28DC3A7C2A7C2B0';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E69CACE59CB0534B55') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='msku' AND HEX(title)='C3A6C593C2ACC3A5C593C2B0534B55';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E5BA97E993BA') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='groupname' AND HEX(title)='C3A5C2BAE28094C3A9E2809CC2BA';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E7AB99E782B9') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='marketplacename' AND HEX(title)='C3A7C2ABE284A2C3A7E2809AC2B9';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E59381E7898C') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='brand' AND HEX(title)='C3A5E2809CC281C3A7E280B0C592';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E4B88AE69EB6E697A5E69C9F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='opendate' AND HEX(title)='C3A4C2B8C5A0C3A6C5BEC2B6C3A6E28094C2A5C3A6C593C5B8';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E594AEE4BBB7') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='price' AND HEX(title)='C3A5E2809DC2AEC3A4C2BBC2B7';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('37E697A5E99480E9878F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='sales7' AND HEX(title)='37C3A6E28094C2A5C3A9E2809DE282ACC3A9E280A1C28F';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('3135E697A5E99480E9878F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='sales15' AND HEX(title)='3135C3A6E28094C2A5C3A9E2809DE282ACC3A9E280A1C28F';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('3330E697A5E99480E9878F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='sales30' AND HEX(title)='3330C3A6E28094C2A5C3A9E2809DE282ACC3A9E280A1C28F';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('37E697A5E8AEA2E58D95E9878F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='order7' AND HEX(title)='37C3A6E28094C2A5C3A8C2AEC2A2C3A5C28DE280A2C3A9E280A1C28F';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('3330E697A5E8AEA2E58D95E9878F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='order30' AND HEX(title)='3330C3A6E28094C2A5C3A8C2AEC2A2C3A5C28DE280A2C3A9E280A1C28F';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E697A5E59D87E99480E9878F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='avgSalesDay' AND HEX(title)='C3A6E28094C2A5C3A5C29DE280A1C3A9E2809DE282ACC3A9E280A1C28F';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('53657373696F6E732837E697A529') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='sessions' AND HEX(title)='53657373696F6E732837C3A6E28094C2A529';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E9A1B5E99DA2E6B58FE8A788E9878F50562837E697A529') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='pv' AND HEX(title)='C3A9C2A1C2B5C3A9C29DC2A2C3A6C2B5C28FC3A8C2A7CB86C3A9E280A1C28F50562837C3A6E28094C2A529';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E8BDACE58C96E78E87') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='conversionRate' AND HEX(title)='C3A8C2BDC2ACC3A5C592E28093C3A7C5BDE280A1';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('427579426F78E58DA0E6AF94') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='buybox' AND HEX(title)='427579426F78C3A5C28DC2A0C3A6C2AFE2809D';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E8AEA2E58D95E59586E59381E695B0') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='unitsOrdered' AND HEX(title)='C3A8C2AEC2A2C3A5C28DE280A2C3A5E280A2E280A0C3A5E2809CC281C3A6E280A2C2B0';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E5B9BFE5918AE69B9DE58589') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='adImpressions' AND HEX(title)='C3A5C2B9C2BFC3A5E28098C5A0C3A6E280BAC29DC3A5E280A6E280B0';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E5B9BFE5918AE782B9E587BB') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='adClicks' AND HEX(title)='C3A5C2B9C2BFC3A5E28098C5A0C3A7E2809AC2B9C3A5E280A1C2BB';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E782B9E587BBE78E87') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='adCtr' AND HEX(title)='C3A7E2809AC2B9C3A5E280A1C2BBC3A7C5BDE280A1';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E5B9BFE5918AE88AB1E8B4B9') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='adSpend' AND HEX(title)='C3A5C2B9C2BFC3A5E28098C5A0C3A8C5A0C2B1C3A8C2B4C2B9';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E5B9BFE5918AE99480E594AEE9A29D') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='adSales' AND HEX(title)='C3A5C2B9C2BFC3A5E28098C5A0C3A9E2809DE282ACC3A5E2809DC2AEC3A9C2A2C29D';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E6AF9BE588A9E6B6A6') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='grossProfit' AND HEX(title)='C3A6C2AFE280BAC3A5CB86C2A9C3A6C2B6C2A6';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E6AF9BE588A9E78E87') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='grossMargin' AND HEX(title)='C3A6C2AFE280BAC3A5CB86C2A9C3A7C5BDE280A1';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E5B9B3E59D87E6AF9BE588A9E6B6A6') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='avgGrossProfit' AND HEX(title)='C3A5C2B9C2B3C3A5C29DE280A1C3A6C2AFE280BAC3A5CB86C2A9C3A6C2B6C2A6';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('464241E58FAFE594AE') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='fbaFulfillable' AND HEX(title)='464241C3A5C28FC2AFC3A5E2809DC2AE';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('464241E58FAFE794A8') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='fbaAvailable' AND HEX(title)='464241C3A5C28FC2AFC3A7E2809DC2A8';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('464241E59CA8E98094') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='fbaInbound' AND HEX(title)='464241C3A5C593C2A8C3A9E282ACE2809D';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E9A284E79599E8BDACE8BF90') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='reservedTransfers' AND HEX(title)='C3A9C2A2E2809EC3A7E280A2E284A2C3A8C2BDC2ACC3A8C2BFC290';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E9A284E79599E5A484E79086E4B8AD') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='reservedProcessing' AND HEX(title)='C3A9C2A2E2809EC3A7E280A2E284A2C3A5C2A4E2809EC3A7C290E280A0C3A4C2B8C2AD';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E9A284E79599E8AEA2E58D95') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='reservedCustomerOrders' AND HEX(title)='C3A9C2A2E2809EC3A7E280A2E284A2C3A8C2AEC2A2C3A5C28DE280A2';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E585A5E5BA93E5A484E79086E4B8AD') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='inboundWorking' AND HEX(title)='C3A5E280A6C2A5C3A5C2BAE2809CC3A5C2A4E2809EC3A7C290E280A0C3A4C2B8C2AD';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E585A5E5BA93E5B7B2E58F91E8B4A7') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='inboundShipped' AND HEX(title)='C3A5E280A6C2A5C3A5C2BAE2809CC3A5C2B7C2B2C3A5C28FE28098C3A8C2B4C2A7';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E585A5E5BA93E6ADA3E59CA8E68EA5E694B6') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='inboundReceiving' AND HEX(title)='C3A5E280A6C2A5C3A5C2BAE2809CC3A6C2ADC2A3C3A5C593C2A8C3A6C5BDC2A5C3A6E2809DC2B6';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('464241E4B88DE58FAFE594AE') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='fbaUnsellable' AND HEX(title)='464241C3A4C2B8C28DC3A5C28FC2AFC3A5E2809DC2AE';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E8B083E69FA5E4B8AD') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='researching' AND HEX(title)='C3A8C2B0C692C3A6C5B8C2A5C3A4C2B8C2AD';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('464241E58FAFE594AEE5A4A9E695B0') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='daysOfSupplyFba' AND HEX(title)='464241C3A5C28FC2AFC3A5E2809DC2AEC3A5C2A4C2A9C3A6E280A2C2B0';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('E5BBBAE8AEAEE8A1A5E8B4A7E9878F') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='suggestedReplenish' AND HEX(title)='C3A5C2BBC2BAC3A8C2AEC2AEC3A8C2A1C2A5C3A8C2B4C2A7C3A9E280A1C28F';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('302D3930E5A4A9') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='age0to90' AND HEX(title)='302D3930C3A5C2A4C2A9';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('39312D313830E5A4A9') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='age91to180' AND HEX(title)='39312D313830C3A5C2A4C2A9';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('3138312D323730E5A4A9') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='age181to270' AND HEX(title)='3138312D323730C3A5C2A4C2A9';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('3237312D333635E5A4A9') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='age271to365' AND HEX(title)='3237312D333635C3A5C2A4C2A9';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('3336352BE5A4A9') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='age365plus' AND HEX(title)='3336352BC3A5C2A4C2A9';
UPDATE db_admin.t_sys_query_field SET title=CONVERT(UNHEX('3330E697A5E98080E8B4A7') USING utf8mb4) WHERE fquery='advanalysiswide' AND ffield='returnCount' AND HEX(title)='3330C3A6E28094C2A5C3A9E282ACE282ACC3A8C2B4C2A7';
