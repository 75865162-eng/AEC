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
[ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ] || fail "JAVA_HOME 未指向可用 JDK（当前 ${JAVA_HOME:-未设}）"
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
  ( cd "$REPO/aec" && mvn -B -pl "$FULL_MODS" -am -DskipTests -Dmaven.test.skip=true \
      -Djava.version=17 clean package ) > "$OUT.mvn.log" 2>&1 \
    || { tail -40 "$OUT.mvn.log"; fail "后端编译失败，详见 $OUT.mvn.log"; }
  grep -q "BUILD SUCCESS" "$OUT.mvn.log" || { tail -40 "$OUT.mvn.log"; fail "后端编译未成功"; }
  log "[mvn] 编译成功"
fi

# ---- 3) 组装 backend/（10 个 jar），并兼容 server-deploy 的 jars/ ----
mkdir -p "$STAGE/backend" "$STAGE/jars"
copy_jar() {
  local src="$REPO/aec/$1" name="$2"
  [ -f "$src" ] || fail "缺失 jar: $src"
  cp "$src" "$STAGE/backend/$name"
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
  [ -f "$STAGE/backend/$j" ] || fail "缺少 systemd 所需 jar: $j"
done
cp -a "$STAGE/backend/." "$STAGE/jars/"
[ "$(find "$STAGE/backend" -name '*.jar' | wc -l)" -eq 10 ] || fail "backend jar 数量不等于 10"
log "[bundle] backend jar 就绪: 10 个，systemd 引用名全部命中"

# ---- 4) 组装 frontend/（前端 dist），并兼容 server-deploy 的 html/ ----
mkdir -p "$STAGE/frontend" "$STAGE/html"
if [ -n "$UI_DIST_TAR" ]; then
  [ -f "$UI_DIST_TAR" ] || fail "UI_DIST_TAR 不存在: $UI_DIST_TAR"
  tar -xzf "$UI_DIST_TAR" -C "$STAGE/frontend"
  if [ -d "$STAGE/frontend/dist" ]; then
    cp -a "$STAGE/frontend/dist/." "$STAGE/frontend/" && rm -rf "$STAGE/frontend/dist"
  fi
elif [ -d "$REPO/aec/aec-ui/dist" ]; then
  log "[ui] 复用仓库已构建 dist: $REPO/aec/aec-ui/dist"
  cp -a "$REPO/aec/aec-ui/dist/." "$STAGE/frontend/"
else
  fail "无前端产物：请先 pnpm build，或通过 UI_DIST_TAR 传入 CI 构建产物"
fi
[ -f "$STAGE/frontend/index.html" ] || fail "frontend 无 index.html"
[ "$(find "$STAGE/frontend" -type f | wc -l)" -gt 100 ] || fail "frontend 文件数异常（<100）"
cp -a "$STAGE/frontend/." "$STAGE/html/"
log "[bundle] frontend 就绪: $(find "$STAGE/frontend" -type f | wc -l) 个文件"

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
python3.11 - "$STAGE" "$FULL_SHA" "$BRANCH" "$JAVA_VER" "$MVN_VER" "$NODE_VER" <<'PY'
import sys, os, json, hashlib, datetime
stage, sha, branch, jver, mver, nver = sys.argv[1:7]
def h(p):
    hh=hashlib.sha256()
    with open(p,'rb') as f:
        for b in iter(lambda:f.read(1<<20),b''): hh.update(b)
    return hh.hexdigest()
jars={}
for root,_,fs in os.walk(os.path.join(stage,'backend')):
    for f in fs:
        if f.endswith('.jar'):
            p=os.path.join(root,f); jars[os.path.relpath(p,stage)]=h(p)
front={}
for root,_,fs in os.walk(os.path.join(stage,'frontend')):
    for f in fs:
        p=os.path.join(root,f); front[os.path.relpath(p,stage)]=h(p)
ver='unknown'
vp=os.path.join(stage,'frontend','version.json')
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
- 结构: backend/(jar) frontend/(dist) config/(仅模板) scripts/ deploy/ docs/
- 校验: \`cd <release> && sha256sum -c checksums.sha256\`
- 部署: 生产端执行 \`deploy-release.sh <release.tar.gz>\`（内部复用 server-deploy.sh 的切换/验收/回滚）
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
