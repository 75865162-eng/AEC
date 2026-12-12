# AEC 生产部署报告（交付物 16）

> 部署时间：2026-12-12 20:09~20:15（首次 e402458b）＋ 20:33 起最终对齐部署　｜　生产入口：https://aecob.com　｜　铁律：本地编译→传包→服务器零编译

## 一、部署基线

| 项 | 值 |
|---|---|
| 首次部署 commit | e402458be4674ef19b2b96480cbead5d7331c31b（含全部整改） |
| **最终对齐 commit** | **6c251ac9a18ce141dbaafd9809ede0a80470cc48**（追加并行流 D7 影子端点修复 86c22bf2 + 18份报告文档；生产=main最新、版本可追溯） |
| 上一版本 | 64313a628e7d（并行流部署） |
| 前端版本戳 | 1797076861768-orjmx2jlc（manifest/html/线上三方一致） |
| 发布包 | release-e402458b.tar.gz (287M) + .sha256 |
| 后端编译 | 本地 mvn 全量 clean package 成功（10服务） |
| 前端编译 | 本地 npm run build 成功（含 gzip 产物） |
| manifest | contains_secrets=false，jars=10，frontend=2388文件 |

## 二、部署流程（全部实测通过）

1. 本地构建发布包：SHA256 OK；
2. 传包到 `/opt/aec/incoming/`：SCP_EXIT=0；
3. 服务器 SHA256 校验：OK；
4. manifest 核对：commit=e402458b，frontend 一致，无密钥；
5. dry-run：校验/预检/备份全通过（备份369M），未切换未重启；
6. 备份当前版本：pre-deploy-20261212-200931；
7. `--apply`：原子切换 → nginx html 挂载重定向 → 10服务启动 → 健康验收 → 自动验收 → 清理旧版本。

## 三、部署结果

| 项 | 结果 |
|---|---|
| 最终版本 | /opt/aec/releases/e402458be467 |
| 服务启动 | gateway/admin/erp/amazon/amazon-adv/finance/data/gen/quote/ai 全部完成 |
| 健康验收 | 通过 |
| 自动验收 | 通过（version_align PASS） |
| 回滚 | 无 |
| 部署报告 | /opt/aec/logs/deployment-report-20261212-200940.json |

## 四、部署后数据迁移

| 脚本 | 迁移前 | 迁移后 | 对账 |
|---|---|---|---|
| 011 forecast60/90治理 | 1440行，18行旧口径 | 18→0，18行标v1.1.0 | 备份18行，对账通过 |
| 012 recalc删除 | 279行，241虚假毛利 | 279→0 | needsdata保持279行 |

## 五、生产复验

| 项 | 结果 |
|---|---|
| 服务状态 | 10/10 running |
| 版本一致性 | manifest/html/线上 version.json 三方一致 |
| API利润查询 | 279行，单一 needsdata 版本，有毛利行=0 |
| version_align | PASS |

## 六、并行工作流处理

部署前发现远端又领先4个提交（D5/D7/D12、合计毛利率引擎、广告指标引擎、影子任务SQL）。按铁律先 stash→合并→恢复→重编译（45引擎单测全通过）→重新构建部署，未覆盖他人提交。
