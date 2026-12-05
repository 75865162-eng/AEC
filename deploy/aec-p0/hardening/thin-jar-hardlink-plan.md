# 发布包瘦 jar + 硬链接去重实施方案

> 状态：代码改造完成 + 本地端到端验证通过，已 commit/push（2026-12-05）。
> 服务端部署后验收（真实启动/注册/接口/性能）为 NOT TESTED，需生产环境执行。
> 目标：在方案 A（消除双份，2.5G→1.3G）基础上，进一步把 10 个 fat jar 的依赖物理去重，
> 发布包 1.3G → 约 318MB，且不改任何业务代码 / 依赖版本、无 Jar Hell、无业务回归。
> 代价：启动机制从 `java -jar` 改为 `-cp classes:lib/*`，需改 3 个部署脚本并做全服务启动回归。

## 一、体积构成（实测，来源 release-final.tar.gz 解压包）

| 项 | 原始 | 说明 |
|---|---|---|
| 10 fat jar 内嵌依赖 | 1361 MB / 2280 个 jar | 每服务各带一套完整依赖 |
| 10 服务业务 classes+资源 | 48 MB | 无法去重（各类不同） |
| 依赖按内容 SHA256 去重 | **270 MB / 436 个唯一文件** | 1844 个依赖跨服务字节级完全相同 |
| 依赖按 artifact 名统一版本 | 234 MB / 395 个 | 仅多省 36MB，但需破坏性改版本 → **放弃** |

结论：真正收益来自「物理去重」，不需要统一版本。

## 二、真冲突 vs 假冲突（类级别交集检测）

- **29 个真冲突**（同名不同版本且类交集>0）：guava 3 版本、poi 3.16/4.1.2、
  hibernate-validator 6.1.6/8.0.2、swagger-annotations 4 版本等。
- **5 个假冲突**（类交集=0）：netty-native 平台变体、okio、swagger-models。
- 应对：**每服务保留自己原有的 lib 目录（版本隔离），跨服务只硬链接「字节完全相同」的 jar**。
  真冲突的两个版本是两个不同文件，各自进各自服务的 lib，绝不会混进同一 classpath → 无 Jar Hell。

## 三、目标 bundle 结构

```
<release>/
  app-classes/<svc>/          # 从 fat jar 解压的 BOOT-INF/classes（10 服务共 48MB，各类不同不可去重）
    com/aec/AdminApplication.class ...
  app-libs/                   # 每服务独立依赖目录（版本隔离）
    .pool/<sha256前16>.jar    # 物理去重池：436 个唯一 jar（270MB）
    admin-boot/               # 299 个 jar 名，字节相同的硬链接到 .pool/
    aec-gateway/
    ...  (共 10 个)
  jars/                       # 保留原 fat jar（兼容/回退用；可选是否删除，见第八节）
  start-map.json              # svc -> Start-Class 映射（从各 MANIFEST 提取）
  html/                       # 前端（不变）
  deploy/ scripts/ docs/ config/
  manifest.json release.json SHA256SUMS checksums.sha256
```

说明：不用「瘦 jar」（jar 内 BOOT-INF/classes 无法作为 -cp classpath 根，实测 ClassNotFound）。
改为直接解压 classes 到目录，用 `-cp "classes目录:lib/*"`，已实测可启动到容器初始化。

## 四、启动机制改造

- 原：`java $OPTS -jar $CURRENT/jars/<name>.jar`
- 新：`java $OPTS -cp "$CURRENT/app-classes/<name>:$CURRENT/app-libs/<name>/*" <Start-Class>`
  - Start-Class 从各 jar 的 MANIFEST 读取并固化到 `start-map.json`。
  - 保留 `--add-opens`、`-Dspring.profiles.active=prod`、`-Dseata.enabled=false` 等原有参数。
- 停服 pgrep：从 `-jar <match>` 改为 `-Daec.instance=<name>`（start-all.sh 已有该标记，
  systemd 需补 `-Daec.instance=<name>` 便于统一识别）。

## 五、部署链路硬链接保留（关键）

server-deploy.sh 增量落盘必须保留 bundle 内硬链接，否则落盘后去重失效：

| 操作 | 默认行为 | 修复 |
|---|---|---|
| `rsync -a --checksum` | ❌ 跨目录硬链接断开 | 加 `-H`（实测 PASS） |
| `cp -a bundle/. $NEW/`（兜底） | ✅ 已保留（实测 PASS） | 无需改 |
| `cp -al $OLD_TARGET/. $NEW/`（增量基线） | ❌ 硬链接断开（实测） | 这是旧版本继承，随后 rsync -aH 会从 bundle 重建硬链接关系，可接受 |

## 六、POC 验证结果（全部本地实测）

| 编号 | 验证项 | 结果 |
|---|---|---|
| POC1 | 分层 jar 可 layertools 提取 | PASS |
| POC2 | PropertiesLauncher 内嵌于 jar | PASS |
| POC3 | 硬链接 tar 打包/解包保留 inode | PASS |
| POC4/5 | 提取 299 lib + 446 classes + 主类齐全 | PASS |
| POC5 | 拆分 classpath 加载 Spring/MybatisPlus/Guava/JDBC | PASS |
| POC6 | 拆分 classpath 启动到 Spring Boot 容器初始化（无 ClassNotFound） | PASS（失败点为 dev profile 缺 Nacos FTP 配置，非 classpath） |
| POC7 | rsync -aH --checksum 保留硬链接 | PASS |
| POC8 | cp -a 保留硬链接 | PASS |

## 七、回退方案

1. 主回退路径：server-deploy 失败自动回滚 + 人工切回上一版 `current` 软链。旧版本若是 fat jar 包（无 `start-map.json`），`setup-systemd.sh`/`start-all.sh` 会自动以 `-jar` 模式启动，无需任何环境变量。
2. 启动模式判断依据是**版本目录内是否存在 `start-map.json`**：存在即 `-cp` 瘦 jar 模式，缺失即 `-jar` fat 模式。代码库**没有** `AEC_USE_FAT_JAR` 运行时开关（勿按旧文档设置该变量，无效）。
3. 若需在同一版本保留 fat jar 应急副本：构建时用 `KEEP_FAT_JARS=1`（牺牲体积，jars/ 与 app-classes/app-libs 并存）；但要让该版本以 `-jar` 启动，须移除其版本目录下的 `start-map.json`（否则仍按 `-cp` 启动）。此为应急手段，非默认回退路径。
4. systemd unit 切换前备份（server-deploy 已有 rollback 链，且回滚会还原切换前 unit）。
5. 一旦启动回归失败，回滚到上一版 current 软链即可（硬链接只影响磁盘占用，不影响回滚语义）。

## 八、实施步骤

1. [x] build-release.sh：新增 app-classes/app-libs 组装 + pool 硬链接 + start-map.json + manifest 适配
2. [x] setup-systemd.sh：ExecStart 双模式（thin -cp / fat -jar）+ -Daec.instance；dry-run 10 unit 两模式均通过
3. [x] start-all.sh：start_jar 双模式 + pgrep -Daec.instance 统一
4. [x] server-deploy.sh：rsync 加 -H（保留硬链接，copy-on-write 不污染旧版本已实测）
5. [x] deploy-release.sh：无需改（只读 manifest.jar_count，保持 10）
6. [x] 本地端到端：worktree 干净构建 → tar.gz 272MB；checksum 0 失败；从实际 bundle 启动到容器初始化；tar 解压硬链接保留
7. [x] commit/push
8. [ ] 服务端部署后验收（NOT TESTED，需生产环境）：10 服务真实启动 + Nacos 注册健康 + 接口 200 + 启动时间/内存对比 + 回滚演练

## 九、实施中修复的两个 bug（本地验证捕获）

1. `KEEP_FAT_JARS` 环境变量未设默认值 → `set -u` 下 unbound：已在脚本开头加 `${KEEP_FAT_JARS:-0}`。
2. setup-systemd.sh 的 ExecStart if/else 块误写进 heredoc 内部（字面文本不执行）→ EXEC_CMD 未赋值 unbound：
   已将 EXEC_CMD 计算移到 heredoc 之前，heredoc 内仅保留 `ExecStart=$EXEC_CMD $app`。dry-run 已验证两模式 10 unit 正确。
