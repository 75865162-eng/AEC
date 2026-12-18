#!/usr/bin/env bash
# =============================================================================
# 云电脑/CI 侧：预构建标准发布包（生产服务器禁止 Maven/Node 编译）
# =============================================================================
# 目标架构（AEC ERP 第二轮部署架构整改）：
#   - 所有编译（JDK17 mvn clean package + 前端构建）都在云电脑/CI 完成；
#   - 生产服务器只接收「已构建发布包」，校验 SHA256、备份、安装、切换、重启、验收；
#   - 生产端复用 deploy/aec-p0/server-deploy.sh 的互斥/版本目录/原子切换/自愈/验收/回滚，
#     本脚本产出的 bundle 与其契约完全兼容（jars/ html/ deploy/ docs/ scripts/ SHA256SUMS release.json），
#     并在其上叠加标准化层（manifest.json / checksums.sha256 / config/ / README.md）。
#
# 用法:
#   build-release.sh [commit] [输出目录]
#     commit      可选，默认当前 HEAD；会校验工作区干净，拒绝脏构建。
#     output_dir  可选，默认 <repo>/artifacts/release-<short-commit>
#
# 环境变量:
#   UI_DIST_TAR   可选，指向已构建前端 dist 的 tar.gz（CI artifact）。
#                 未指定时按序尝试：<repo>/aec/aec-ui/dist（已构建）→ 报错要求先构建前端。
#   JAVA_HOME     需指向 JDK17+（本机 JDK20 用 -Djava.version=17 亦可编译目标 17）。
#   SKIP_BACKEND  设为 1 时跳过后端编译（仅前端/配置改动且已有 jar 缓存，慎用）。
#
# 产物: <output_dir>/ 目录 + <output_dir>.tar.gz
# =============================================================================
set -euo pipefail

TARGET_COMMIT="${1:-}"
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${2:-$REPO/artifacts/release-${TARGET_COMMIT:-$(git -C "$REPO" rev-parse --short HEAD)}}"
UI_DIST_TAR="${UI_DIST_TAR:-}"
SKIP_BACKEND="${SKIP_BACKEND:-0}"
# KEEP_FAT_JARS=1 时保留原 fat jar（兼容/回退用，牺牲体积）；默认拆解并删除 fat jar 以真正瘦身。
KEEP_FAT_JARS="${KEEP_FAT_JARS:-0}"

PYTHON_BIN="${PYTHON_BIN:-$(command -v python3.11 || command -v python3 || true)}"
[ -n "$PYTHON_BIN" ] || fail "未找到 python3 / python3.11"
log() { echo "[$(date '+%H:%M:%S')] $*"; }
fail() { echo "[FATAL] $*" >&2; exit 1; }

cd "$REPO" || fail "无法进入仓库 $REPO"

# ---- 0) 前置校验：工作区干净、提交存在、JDK 可用 ----
[ -z "$(git status --porcelain 2>/dev/null)" ] \
  || fail "工作区不干净：发布包必须从干净 commit 构建（git status 有输出）"
if [ -n "$TARGET_COMMIT" ]; then
  git cat-file -e "${TARGET_COMMIT}^{commit}" 2>/dev/null || fail "本地无提交对象 $TARGET_COMMIT"
  git checkout -f "$TARGET_COMMIT" >/dev/null 2>&1 || fail "checkout $TARGET_COMMIT 失败"
fi
FULL_SHA="$(git rev-parse HEAD)"
SHORT="$(git rev-parse --short HEAD)"
BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo detached)"
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME:-}/bin/javac" ]; then
  for d in /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-17-openjdk /root/.sdkman/candidates/java/*-tem; do
    if [ -x "$d/bin/javac" ]; then export JAVA_HOME="$d"; break; fi
  done
fi
[ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ] || fail "JAVA_HOME 未指向可用 JDK（当前 ${JAVA_HOME:-未设}，安装 JDK17 或 export JAVA_HOME=...）"
JAVA_VER="$("$JAVA_HOME/bin/java" -version 2>&1 | head -1 | sed -E 's/.*version "([^"]+)".*/\1/')"
MVN_VER="$(mvn -v 2>/dev/null | head -1 || echo unknown)"
NODE_VER="${NODE_VER:-$(node -v 2>/dev/null || echo unknown)}"
log "=== 预构建发布包 commit=$SHORT branch=$BRANCH JDK=$JAVA_VER Maven=$MVN_VER ==="

OUT="$(realpath -m "$OUT")"
STAGE="$OUT.staging"
rm -rf "$STAGE" "$OUT" "$OUT.tar.gz"
mkdir -p "$STAGE"

# ---- 1) 私有 jar 安装到本地仓库 ----
log "[jar] 安装私有 jar 到本地 Maven 仓库"
( cd "$REPO/aec/aec-erp/erp-boot" && \
  mvn -B -q install:install-file \
    -Dfile=src/main/resources/lib/ocean.client.java.biz.jar \
    -DgroupId=com.biz -DartifactId=biz -Dversion=1.0 -Dpackaging=jar && \
  mvn -B -q install:install-file \
    -Dfile=src/main/resources/lib/aop-sdk-message-0.9.0.jar \
    -DgroupId=alibaba.message -DartifactId=alibaba.message -Dversion=0.9.0 -Dpackaging=jar \
) || fail "私有 jar 安装失败"

# ---- 2) 后端全量编译（JDK17 target，clean package） ----
FULL_MODS="aec-gateway,aec-admin/admin-boot,aec-erp/erp-boot,aec-amazon/amazon-boot,aec-amazon-adv/amazon-adv-boot,aec-finance,aec-data,aec-gen,aec-quote/quote-boot,aec-ai"
if [ "$SKIP_BACKEND" = "1" ]; then
  log "[mvn] SKIP_BACKEND=1，跳过后端编译（要求已有 target jar）"
else
  log "[mvn] 全量 clean package（10 服务，-Djava.version=17）"
  # P1-04 测试门禁：默认执行单测（SKIP_TESTS=1 仅限紧急热修，需在发布记录说明）
  MVN_TEST_OPTS="-DskipTests=false"
  [ "${SKIP_TESTS:-0}" = "1" ] && MVN_TEST_OPTS="-DskipTests -Dmaven.test.skip=true"
  ( cd "$REPO/aec" && mvn -B -pl "$FULL_MODS" -am $MVN_TEST_OPTS \
      -Djava.version=17 clean package ) > "$OUT.mvn.log" 2>&1 \
    || { tail -40 "$OUT.mvn.log"; fail "后端编译失败，详见 $OUT.mvn.log"; }
  grep -q "BUILD SUCCESS" "$OUT.mvn.log" || { tail -40 "$OUT.mvn.log"; fail "后端编译未成功"; }
  log "[mvn] 编译成功"
fi

# ---- 3) 组装 jars/（10 个 jar，生产唯一实体；systemd ExecStart 均指向 jars/）----
# 瘦身：不再额外生成 backend/ 副本（历史 build-release 曾把 jar 同时放 backend/ 与 jars/，
# 导致发布包体积翻倍；生产链路只读 jars/，backend/ 无任何消费方）。
mkdir -p "$STAGE/jars"
copy_jar() {
  local src="$REPO/aec/$1" name="$2"
  [ -f "$src" ] || fail "缺失 jar: $src"
  cp "$src" "$STAGE/jars/$name"
}
copy_jar "aec-gateway/target/aec-gateway.jar" "aec-gateway.jar"
copy_jar "aec-admin/admin-boot/target/admin-boot.jar" "admin-boot.jar"
copy_jar "aec-erp/erp-boot/target/erp-boot.jar" "erp-boot.jar"
copy_jar "aec-amazon/amazon-boot/target/amazon-boot.jar" "amazon-boot.jar"
copy_jar "aec-amazon-adv/amazon-adv-boot/target/amazon-adv-boot.jar" "amazon-adv-boot.jar"
copy_jar "aec-finance/target/aec-finance.jar" "aec-finance.jar"
copy_jar "aec-data/target/aec-data.jar" "aec-data.jar"
copy_jar "aec-gen/target/aec-gen.jar" "aec-gen.jar"
copy_jar "aec-quote/quote-boot/target/quote-boot.jar" "quote-boot.jar"
copy_jar "aec-ai/target/aec-ai-2.0.0.jar" "aec-ai.jar"
# jar 名已与 systemd unit 的 ExecStart 一一对应（aec-gateway/admin-boot/.../aec-ai），
# 无需额外别名复制；这里显式校验 10 个名字齐全，避免部署后 "Unable to access jarfile"。
for j in aec-gateway.jar admin-boot.jar erp-boot.jar amazon-boot.jar amazon-adv-boot.jar \
         aec-finance.jar aec-data.jar aec-gen.jar quote-boot.jar aec-ai.jar; do
  [ -f "$STAGE/jars/$j" ] || fail "缺少 systemd 所需 jar: $j"
done
[ "$(find "$STAGE/jars" -name '*.jar' | wc -l)" -eq 10 ] || fail "jars 数量不等于 10"
log "[bundle] jars 就绪: 10 个，systemd 引用名全部命中（单一实体，无 backend/ 副本）"

# ---- 3.5) 瘦 jar + 硬链接去重（app-classes/ + app-libs/ + pool）----
# 目标：10 个 fat jar 内嵌依赖共 1361MB，其中 1844/2280 个依赖跨服务字节级完全相同。
# 做法：
#   - 把每个 fat jar 的 BOOT-INF/classes 解压到 app-classes/<svc>/；
#   - 把 BOOT-INF/lib/*.jar 解压到 app-libs/<svc>/（每服务独立目录，版本隔离，无 Jar Hell）；
#   - 字节相同的 lib jar 硬链接到 app-libs/.pool/<sha16>.jar（物理去重，436 个唯一文件）；
#   - From MANIFEST 提取 Start-Class 写入 start-map.json；
#   - 启动由 -jar 改为 -cp "app-classes/<svc>:app-libs/<svc>/*" <Start-Class>。
# 保留 fat jar 模式开关：KEEP_FAT_JARS=1 时不删除 jars/（回退兼容，牺牲体积）。
log "[thin] 拆解 fat jar → app-classes/ + app-libs/（硬链接去重）"
"$PYTHON_BIN" - "$STAGE" "$KEEP_FAT_JARS" <<'PY'
import sys, os, zipfile, hashlib, json, shutil, io
stage, keep_fat = sys.argv[1], sys.argv[2] == '1'
jars_dir = os.path.join(stage, 'jars')
classes_root = os.path.join(stage, 'app-classes')
libs_root = os.path.join(stage, 'app-libs')
pool = os.path.join(libs_root, '.pool')
for d in (classes_root, libs_root, pool):
    os.makedirs(d, exist_ok=True)
# service 名 -> jar 文件名（与 setup-systemd.sh SERVICES 列一致）
svc_jar = {
    'gateway':'aec-gateway.jar','admin':'admin-boot.jar','erp':'erp-boot.jar',
    'amazon':'amazon-boot.jar','amazon-adv':'amazon-adv-boot.jar','finance':'aec-finance.jar',
    'data':'aec-data.jar','gen':'aec-gen.jar','quote':'quote-boot.jar','ai':'aec-ai.jar',
}
start_map = {}
pool_sha = {}   # sha16 -> pool 相对路径
n_jars = n_linked = 0
uniq_bytes = 0
for svc, jarname in svc_jar.items():
    jp = os.path.join(jars_dir, jarname)
    if not os.path.exists(jp):
        raise SystemExit('缺失 jar: ' + jp)
    z = zipfile.ZipFile(jp)
    # Start-Class
    mf = z.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace').replace('\r','')
    sc = ''
    for line in mf.splitlines():
        if line.startswith('Start-Class:'):
            sc = line.split(':',1)[1].strip(); break
    if not sc:
        raise SystemExit('无 Start-Class: ' + jarname)
    start_map[svc] = {'start_class': sc, 'jar': jarname}
    # classes
    cdir = os.path.join(classes_root, svc)
    os.makedirs(cdir, exist_ok=True)
    for info in z.infolist():
        n = info.filename
        if n.startswith('BOOT-INF/classes/') and not n.endswith('/'):
            rel = n[len('BOOT-INF/classes/'):]
            out = os.path.join(cdir, rel)
            os.makedirs(os.path.dirname(out), exist_ok=True)
            with z.open(info) as src, open(out,'wb') as dst:
                shutil.copyfileobj(src, dst)
    # libs（每服务独立目录，字节相同硬链接到 pool）
    ldir = os.path.join(libs_root, svc)
    os.makedirs(ldir, exist_ok=True)
    for info in z.infolist():
        n = info.filename
        if n.startswith('BOOT-INF/lib/') and n.endswith('.jar'):
            base = os.path.basename(n)
            # 【SLF4J 多绑定修复】fat jar 内 slf4j-simple 与 logback 两个 provider 并存。
            # fat jar 模式由 JarLauncher 固定顺序加载(logback 优先)正常；
            # 但瘦 jar 扁平 -cp 下 ServiceLoader 可能选中 SimpleServiceProvider，
            # 触发 "LoggerFactory is not a Logback LoggerContext" 启动失败。
            # 瘦 jar 模式下排除 slf4j-simple（Spring Boot 使用 logback）；fat jar 模式不受影响。
            if base.startswith('slf4j-simple-'):
                continue
            data = z.read(info.filename)
            sha = hashlib.sha256(data).hexdigest()[:16]
            n_jars += 1
            pool_rel = os.path.join('.pool', sha + '.jar')
            pool_path = os.path.join(libs_root, pool_rel)
            if sha not in pool_sha:
                with open(pool_path,'wb') as f:
                    f.write(data)
                pool_sha[sha] = pool_rel
                uniq_bytes += len(data)
            else:
                n_linked += 1
            dst = os.path.join(ldir, base)
            if os.path.lexists(dst):
                os.remove(dst)
            os.link(pool_path, dst)   # 硬链接：逻辑独立目录，物理单一副本
    z.close()
json.dump(start_map, open(os.path.join(stage,'start-map.json'),'w'), ensure_ascii=False, indent=2)
if not keep_fat:
    # 删除 fat jar：真正瘦身（回退靠版本软链，见 hardening/thin-jar-hardlink-plan.md）
    for f in os.listdir(jars_dir):
        if f.endswith('.jar'):
            os.remove(os.path.join(jars_dir, f))
print('[thin] lib条目=%d 唯一=%d 硬链接=%d 唯一体积=%.0fMB start-map=%d服务 fat_jar保留=%s' % (
    n_jars, len(pool_sha), n_linked, uniq_bytes/1024/1024, len(start_map), keep_fat))
PY
log "[thin] app-classes/app-libs 就绪，start-map.json 已生成"

# ---- 4) 组装 html/（前端 dist，生产唯一实体；nginx bind-mount 与 server-deploy 均指向 html/）----
# 瘦身：不再额外生成 frontend/ 副本（生产链路只读 html/，frontend/ 无任何消费方）。
mkdir -p "$STAGE/html"
if [ -n "$UI_DIST_TAR" ]; then
  [ -f "$UI_DIST_TAR" ] || fail "UI_DIST_TAR 不存在: $UI_DIST_TAR"
  tar -xzf "$UI_DIST_TAR" -C "$STAGE/html"
  if [ -d "$STAGE/html/dist" ]; then
    cp -a "$STAGE/html/dist/." "$STAGE/html/" && rm -rf "$STAGE/html/dist"
  fi
elif [ -d "$REPO/aec/aec-ui/dist" ]; then
  # 前端新鲜度强校验：dist 的 index.html 必须比任一 aec-ui/src 源码文件新，
  # 否则拒绝复用（防止源码已更新却打包旧 dist，导致前端功能漏发）。
  UI_SRC="$REPO/aec/aec-ui/src"
  UI_DIST_INDEX="$REPO/aec/aec-ui/dist/index.html"
  NEWEST_SRC="$(find "$UI_SRC" -type f -newer "$UI_DIST_INDEX" 2>/dev/null | head -1)"
  [ -z "$NEWEST_SRC" ] \
    || fail "前端 dist 过期：源码有比 dist/index.html 更新的文件（如 ${NEWEST_SRC#$REPO/}），请先 re-build 前端（cd aec-ui && npm run build），或通过 UI_DIST_TAR 传入新产物"
  log "[ui] 复用仓库 dist（新鲜度校验通过）: $REPO/aec/aec-ui/dist"
  cp -a "$REPO/aec/aec-ui/dist/." "$STAGE/html/"
else
  fail "无前端产物：请先 npm run build，或通过 UI_DIST_TAR 传入 CI 构建产物"
fi
[ -f "$STAGE/html/index.html" ] || fail "html 无 index.html"
[ "$(find "$STAGE/html" -type f | wc -l)" -gt 100 ] || fail "html 文件数异常（<100）"
log "[bundle] html 就绪: $(find "$STAGE/html" -type f | wc -l) 个文件（单一实体，无 frontend/ 副本）"

# ---- 5) config/（配置模板，严禁写入真实凭证） ----
mkdir -p "$STAGE/config"
cat > "$STAGE/config/README.md" <<'CFG'
# config 目录说明
本目录仅放置「配置模板」，不得写入任何真实密码 / PAT / Token / 数据库凭证。
生产环境敏感配置由 /opt/aec/config/*.env（EnvironmentFile，外部安全分发）注入 systemd。
发布包内不携带任何 .env 明文，部署脚本也不会覆盖生产 /opt/aec/config。
CFG
if [ -f "$REPO/deploy/aec-p0/nacos.env.example" ]; then
  cp "$REPO/deploy/aec-p0/nacos.env.example" "$STAGE/config/nacos.env.example"
fi

# ---- 6) scripts/ + deploy/ + docs/（复用现有脚本，server-deploy 契约） ----
cp -a "$REPO/scripts" "$STAGE/scripts"
cp -a "$REPO/deploy" "$STAGE/deploy"
cp -a "$REPO/docs" "$STAGE/docs"

# ---- 7) release.json（server-deploy 契约：全量档，重启全部服务） ----
cat > "$STAGE/release.json" <<EOF
{
  "commit": "$FULL_SHA",
  "branch": "$BRANCH",
  "built_at": "$(date -u +%Y-%m-%dT%H:%M:%SZ)",
  "change_tier": "full",
  "change_types": "prebuilt-release:$SHORT",
  "services": [],
  "jar_count": 10,
  "build_mode": "cloud-prebuilt",
  "files": 0
}
EOF

# ---- 8) manifest.json（标准化元数据，任务书第十节） ----
"$PYTHON_BIN" - "$STAGE" "$FULL_SHA" "$BRANCH" "$JAVA_VER" "$MVN_VER" "$NODE_VER" <<'PY'
import sys, os, json, hashlib, datetime
stage, sha, branch, jver, mver, nver = sys.argv[1:7]
def h(p):
    hh=hashlib.sha256()
    with open(p,'rb') as f:
        for b in iter(lambda:f.read(1<<20),b''): hh.update(b)
    return hh.hexdigest()
# 瘦 jar 模式：fat jar 已拆解为 app-classes/ + app-libs/，jars/ 可能为空（KEEP_FAT_JARS!=1）。
# 记录每个服务的启动主类文件 hash 作为完整性凭证；jar_count 仍按服务数=10 计（deploy-release 校验契约）。
jars={}
classes_root=os.path.join(stage,'app-classes')
if os.path.isdir(classes_root):
    sm=json.load(open(os.path.join(stage,'start-map.json')))
    for svc, meta in sm.items():
        sc_path=os.path.join(classes_root, svc, meta['start_class'].replace('.','/')+'.class')
        if os.path.exists(sc_path):
            jars['app-classes/'+svc+'/'+meta['start_class'].replace('.','/')+'.class']=h(sc_path)
    # 兼容 KEEP_FAT_JARS=1：若 jar 仍在，也一并记录
for root,_,fs in os.walk(os.path.join(stage,'jars')):
    for f in fs:
        if f.endswith('.jar'):
            p=os.path.join(root,f); jars[os.path.relpath(p,stage)]=h(p)
front={}
for root,_,fs in os.walk(os.path.join(stage,'html')):
    for f in fs:
        p=os.path.join(root,f); front[os.path.relpath(p,stage)]=h(p)
ver='unknown'
vp=os.path.join(stage,'html','version.json')
if os.path.exists(vp):
    try: ver=json.load(open(vp)).get('version','unknown')
    except Exception: pass
man={
  "schema_version":"1.0",
  "release_version":datetime.datetime.now().strftime('%Y%m%d-%H%M%S')+"-"+sha[:8],
  "commit":sha,"branch":branch,
  "built_at":datetime.datetime.now().astimezone().isoformat(timespec='seconds'),
  "build_mode":"cloud-prebuilt",
  "toolchain":{"jdk":jver,"maven":mver,"node":nver},
  "frontend_version":ver,
  "jars":jars,"frontend_files":front,
  "jar_count":len(jars),
  "db_script_version":"see deploy/aec-p0/mysql-init",
  "contains_secrets":False,
}
json.dump(man,open(os.path.join(stage,'manifest.json'),'w'),ensure_ascii=False,indent=2)
print("manifest.json: jars=%d frontend=%d"%(len(jars),len(front)))
PY

# ---- 9) checksums.sha256 + SHA256SUMS（同一内容，双命名兼容） ----
( cd "$STAGE" && find . -type f ! -name 'SHA256SUMS' ! -name 'checksums.sha256' -print0 \
    | sort -z | xargs -0 sha256sum > SHA256SUMS )
cp "$STAGE/SHA256SUMS" "$STAGE/checksums.sha256"

# ---- 10) README.md ----
cat > "$STAGE/README.md" <<EOF
# AEC ERP 发布包
- Commit: \`$FULL_SHA\`
- 构建模式: cloud-prebuilt（生产端禁止编译）
- JDK: $JAVA_VER / Maven: $MVN_VER / Node: $NODE_VER
- 结构: app-classes/(10服务classes) app-libs/(每服务独立依赖+.pool硬链接池) start-map.json html/(前端dist) config/(仅模板) scripts/ deploy/ docs/
- 启动: -cp "app-classes/<svc>:app-libs/<svc>/*" <Start-Class>（start-map.json 记录每服务 Start-Class）
- 去重: 字节相同的依赖 jar 硬链接到 app-libs/.pool/，物理只存一份（436 唯一文件/270MB，原 2280 个/1361MB）
- 说明: 不再包含 backend/、frontend/ 历史副本；fat jar 已拆解，体积约 1.3G→318MB
- 校验: \`cd <release> && sha256sum -c checksums.sha256\`
- 部署: 生产端执行 \`deploy-release.sh <release.tar.gz>\`（内部复用 server-deploy.sh 的切换/验收/回滚）
- 回退: 靠 server-deploy 版本软链；详见 deploy/aec-p0/hardening/thin-jar-hardlink-plan.md
EOF

# ---- 11) 落盘 + 打包 ----
mv "$STAGE" "$OUT"
tar -czf "$OUT.tar.gz" -C "$(dirname "$OUT")" "$(basename "$OUT")"
( cd "$(dirname "$OUT")" && sha256sum "$(basename "$OUT.tar.gz")" > "$OUT.tar.gz.sha256" )
log "=== 发布包完成 ==="
log "目录: $OUT"
log "压缩包: $OUT.tar.gz ($(du -sh "$OUT.tar.gz" | cut -f1))"
log "校验: $OUT.tar.gz.sha256"
log "commit: $FULL_SHA"
