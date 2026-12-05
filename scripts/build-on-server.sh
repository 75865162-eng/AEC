#!/usr/bin/env bash
# 服务器本地编译部署（方式A）：绕开海外 runner 传 1.5GB bundle 的慢链路。
# 用法: build-on-server.sh [commit] [services]
#   commit   可选：指定则 git checkout 到该提交；缺省用当前 HEAD。
#   services 可选：逗号分隔服务名(gateway/admin/erp/amazon/amazon-adv/finance/data/gen/quote/ai)，
#             只重编译并重启这些服务，其余 jar 复用当前版本；ui=只切前端不碰后端；
#             留空/full=全量（默认，行为与旧版完全一致）。服务名须与 server-deploy.sh 的 aec-<svc> 一致。
# 流程: git 增量更新 -> 私有jar + mvn 后端编译 -> 解压 CI 推送的前端 dist -> 组装 bundle -> 调 server-deploy.sh 原子切换+验收。
# 分工: 后端 jar 在服务器本地编译（阿里云镜像+缓存，根治 1.5GB 国际链路）；
#       前端 dist 由 CI 在内存充足环境编译后推送（$UI_DIST_TAR，约 9-26M）。
# 红线: 严禁在服务器跑 vite build —— 实测即使限制 2048m heap 仍在 gzip 阶段被 OOM killer 杀死(exit 137)，
#       会拖垮同机 10 个生产 Java 服务（服务器仅 7.5Gi 内存）。
set -uo pipefail

# 架构升级(494bb53d)要求 JDK17：CI 经 ssh 非登录 shell 执行本脚本，默认 JAVA_HOME 可能仍是 11，
# 导致 -Djava.version=17 用 JDK11 的 javac 编译失败(unsupported release)。此处显式锁定 JDK17。
JDK17_HOME=/usr/lib/jvm/java-17-openjdk-amd64
if [ -x "$JDK17_HOME/bin/java" ]; then
  export JAVA_HOME="$JDK17_HOME"
  export PATH="$JDK17_HOME/bin:$PATH"
else
  echo "[FATAL] 未找到 JDK17 ($JDK17_HOME)，架构升级后无法编译，请先安装 openjdk-17-jdk-headless" >&2
  exit 1
fi

TARGET_COMMIT="${1:-}"
# 目录支持环境变量覆盖（默认沿用已验证路径，向后兼容）；CI 通过 SOURCE_DIR 透传。
SRC="${SOURCE_DIR:-/home/ubuntu/aec-src}"
ROOT="${ROOT_DIR:-/opt/aec}"
BUNDLE="$ROOT/.build-bundle"

log() { echo "[$(date '+%H:%M:%S')] $*"; }
fail() { echo "[FATAL] $*" >&2; exit 1; }

# ---- 变更范围档位（与 server-deploy.sh 的 change_tier 契约一致） ----
SERVICES="${2:-}"   # 逗号分隔服务名 / ui / 空或 full(全量)
# 服务名 -> Maven 模块路径（与下方 jar 组装表一一对应）
declare -A SVC_MODULE=(
  [gateway]="aec-gateway"
  [admin]="aec-admin/admin-boot"
  [erp]="aec-erp/erp-boot"
  [amazon]="aec-amazon/amazon-boot"
  [amazon-adv]="aec-amazon-adv/amazon-adv-boot"
  [finance]="aec-finance"
  [data]="aec-data"
  [gen]="aec-gen"
  [quote]="aec-quote/quote-boot"
  [ai]="aec-ai"
)
if [ -z "$SERVICES" ] || [ "$SERVICES" = "full" ]; then
  CHANGE_TIER="full"
elif [ "$SERVICES" = "ui" ]; then
  CHANGE_TIER="ui"
else
  CHANGE_TIER="svc"
fi
SVC_LIST=()
if [ "$CHANGE_TIER" = "svc" ]; then
  IFS=',' read -ra SVC_LIST <<< "$SERVICES"
  for sv in "${SVC_LIST[@]}"; do
    [ -n "${SVC_MODULE[$sv]:-}" ] \
      || fail "未知服务名: $sv（可选: gateway admin erp amazon amazon-adv finance data gen quote ai）"
  done
fi
log "[scope] 部署档位=$CHANGE_TIER 指定服务=${SERVICES:-全量}"

# ---- 0) 单实例互斥 ----
LOCK="$ROOT/.build.lock"
if ! mkdir "$LOCK" 2>/dev/null; then
  fail "另一个 build-on-server 正在运行（锁: $LOCK）"
fi
trap 'rmdir "$LOCK" 2>/dev/null || true' EXIT

log "=== 方式A：服务器本地编译部署 ==="

# ---- 1) 源码增量更新 ----
cd "$SRC" || fail "源码目录不存在: $SRC"
# 服务器到 GitHub 的 HTTPS 链路不稳，git fetch 可能无限期挂起（实测卡死）。
# 加 timeout + 有限重试；全部失败时：若已指定 commit 且本地存在该对象则用本地代码
# （兼容 bundle 注入/离线场景），否则明确失败，绝不带过期代码进入编译部署。
FETCH_TIMEOUT="${FETCH_TIMEOUT:-45}"
FETCH_RETRY="${FETCH_RETRY:-3}"
fetch_ok=0
for attempt in $(seq 1 "$FETCH_RETRY"); do
  log "[git] 拉取最新源码（第 $attempt/$FETCH_RETRY 次，超时 ${FETCH_TIMEOUT}s）"
  # 日志写文件，直接判断 timeout+git 的退出码（避免管道 tail 吞掉退出码）
  if timeout "$FETCH_TIMEOUT" git fetch origin main --depth 1 > /tmp/build-on-server-fetch.log 2>&1; then
    tail -3 /tmp/build-on-server-fetch.log
    fetch_ok=1; break
  else
    tail -3 /tmp/build-on-server-fetch.log
  fi
done
if [ "$fetch_ok" -ne 1 ]; then
  if [ -n "$TARGET_COMMIT" ] && git cat-file -e "${TARGET_COMMIT}^{commit}" 2>/dev/null; then
    log "[git][warn] fetch 全部失败，但本地已有目标 commit $TARGET_COMMIT，沿用本地代码继续"
  else
    fail "git fetch 失败 $FETCH_RETRY 次且本地无可用目标 commit；拒绝用过期代码部署（可检查网络或传 TARGET_COMMIT）"
  fi
fi
if [ -n "$TARGET_COMMIT" ]; then
  # 直接判断 git checkout 退出码（管道 tail 会吞掉退出码）
  if git checkout -f "$TARGET_COMMIT" > /tmp/build-on-server-co.log 2>&1; then
    tail -2 /tmp/build-on-server-co.log
  else
    tail -5 /tmp/build-on-server-co.log
    fail "checkout $TARGET_COMMIT 失败（本地无此 commit 对象？）"
  fi
  # 校验 HEAD 确实落到目标 commit，防止静默失败导致用旧代码部署
  [ "$(git rev-parse HEAD)" = "$(git rev-parse "$TARGET_COMMIT^{commit}")" ] \
    || fail "checkout 后 HEAD 与目标 commit $TARGET_COMMIT 不一致"
else
  git reset --hard origin/main 2>&1 | tail -2
fi
COMMIT=$(git rev-parse --short HEAD)
log "[git] 当前 HEAD: $COMMIT"

# ---- 2) 私有 jar 安装 ----
cd "$SRC/aec/aec-erp/erp-boot" || fail "缺失 erp-boot 目录"
log "[jar] 安装私有 jar"
mvn -B -q install:install-file \
  -Dfile=src/main/resources/lib/ocean.client.java.biz.jar \
  -DgroupId=com.biz -DartifactId=biz -Dversion=1.0 -Dpackaging=jar 2>&1 | tail -2
mvn -B -q install:install-file \
  -Dfile=src/main/resources/lib/aop-sdk-message-0.9.0.jar \
  -DgroupId=alibaba.message -DartifactId=alibaba.message -Dversion=0.9.0 -Dpackaging=jar 2>&1 | tail -2

# ---- 3) 后端编译（按档位：full 全量 / svc 增量 / ui 跳过） ----
cd "$SRC/aec" || fail "缺失 aec 目录"
FULL="aec-gateway,aec-admin/admin-boot,aec-erp/erp-boot,aec-amazon/amazon-boot,aec-amazon-adv/amazon-adv-boot,aec-finance,aec-data,aec-gen,aec-quote/quote-boot,aec-ai"
BUILD_MODS="$FULL"
case "$CHANGE_TIER" in
  ui)
    log "[mvn] ui 档位：跳过后端编译（只切前端 dist），后端 jar 全部复用当前版本"
    ;;
  svc)
    BUILD_MODS=""
    for sv in "${SVC_LIST[@]}"; do BUILD_MODS="$BUILD_MODS,${SVC_MODULE[$sv]}"; done
    BUILD_MODS="${BUILD_MODS#,}"
    log "[mvn] svc 档位：只编译 ${SVC_LIST[*]}（模块: $BUILD_MODS，-am 带上游依赖）"
    ;;
  *)
    log "[mvn] full 档位：全量编译 10 个服务（阿里云镜像 + 本地缓存）"
    ;;
esac
if [ "$CHANGE_TIER" != "ui" ]; then
  # 【2026-12-04 根治】必须 clean：mvn 增量编译不会删除 src 中已移除的资源文件，
  # 残留在 target/classes 会被 package 打进 jar。实测 finance 删除
  # AutoConfiguration.imports（死配置 RemoteAmazonFallbackFactory）后，旧 imports
  # 仍残留在 target/classes 被打进 jar，导致 Boot3 启动报
  # "Unable to read meta-data for RemoteAmazonFallbackFactory" 无限重启。
  # 加 clean 确保删除的源文件/资源不残留，根治此类删除型改动。
  mvn -B -pl "$BUILD_MODS" -am -DskipTests -Dmaven.test.skip=true -Djava.version=17 clean package \
    > /tmp/build-on-server-mvn.log 2>&1 || { tail -30 /tmp/build-on-server-mvn.log; fail "后端编译失败"; }
  grep -q "BUILD SUCCESS" /tmp/build-on-server-mvn.log || { tail -30 /tmp/build-on-server-mvn.log; fail "后端编译未成功"; }
  log "[mvn] 编译成功"
fi

# ---- 4) 前端 dist（严禁在服务器编译：vite build 会 OOM 拖垮生产 JVM） ----
# 服务器仅 7.5Gi 内存且跑 10 个 Java 服务（约 4.8GB），实测 vite build 即使限制
# --max-old-space-size=2048 仍在 computing gzip size 阶段被 OOM killer 杀死（exit 137）。
# 前端 dist 必须由 CI/外部在内存充足的环境编译后，scp 到 $UI_DIST_TAR（约 9-26M，传输不卡）。
UI_DIST_TAR="${UI_DIST_TAR:-/opt/aec/.ui-dist.tar.gz}"
[ -f "$UI_DIST_TAR" ] || fail "缺少前端 dist 包: $UI_DIST_TAR（需由 CI 编译后推送；禁止在服务器本地 vite build）"
log "[ui] 使用外部编译的前端 dist: $UI_DIST_TAR ($(du -sh "$UI_DIST_TAR" | cut -f1))"

# ---- 5) 组装 bundle（对齐 server-deploy.sh 契约） ----
log "[bundle] 组装部署包"
rm -rf "$BUNDLE" && mkdir -p "$BUNDLE"
# jar：复用 jar-scope.sh 的映射，统一命名。
# 增量档位下：本次变更的服务取新编译产物，未变更的服务从当前版本目录复用，
# 保证 bundle 始终含全部 10 个 jar（server-deploy.sh 的 rsync --delete 会删除 bundle 中缺失的文件）。
OLD_RELEASE=""
if [ -e "$ROOT/current" ]; then OLD_RELEASE="$(readlink -f "$ROOT/current" 2>/dev/null || true)"; fi
need_rebuild() {
  case "$CHANGE_TIER" in
    full) return 0 ;;
    ui)   return 1 ;;
    svc)  local sv; for sv in "${SVC_LIST[@]}"; do [ "$sv" = "$1" ] && return 0; done; return 1 ;;
  esac
}
jar_reused=0
while IFS='|' read -r svc path name; do
  mkdir -p "$BUNDLE/jars"
  if need_rebuild "$svc"; then
    cp "$SRC/$path" "$BUNDLE/jars/$name" 2>/dev/null || fail "缺失 jar: $path"
  else
    [ -n "$OLD_RELEASE" ] && [ -f "$OLD_RELEASE/jars/$name" ] \
      || fail "增量档需复用当前版本的 $name，但未找到（$OLD_RELEASE/jars/$name）；请改用全量部署"
    cp -a "$OLD_RELEASE/jars/$name" "$BUNDLE/jars/$name" \
      || fail "复用 jar 失败: $OLD_RELEASE/jars/$name"
    jar_reused=$((jar_reused+1))
  fi
done <<'EOF'
gateway|aec/aec-gateway/target/aec-gateway.jar|aec-gateway.jar
admin|aec/aec-admin/admin-boot/target/admin-boot.jar|admin-boot.jar
erp|aec/aec-erp/erp-boot/target/erp-boot.jar|erp-boot.jar
amazon|aec/aec-amazon/amazon-boot/target/amazon-boot.jar|amazon-boot.jar
amazon-adv|aec/aec-amazon-adv/amazon-adv-boot/target/amazon-adv-boot.jar|amazon-adv-boot.jar
finance|aec/aec-finance/target/aec-finance.jar|aec-finance.jar
data|aec/aec-data/target/aec-data.jar|aec-data.jar
gen|aec/aec-gen/target/aec-gen.jar|aec-gen.jar
quote|aec/aec-quote/quote-boot/target/quote-boot.jar|quote-boot.jar
ai|aec/aec-ai/target/aec-ai-2.0.0.jar|aec-ai.jar
EOF
[ "$(find "$BUNDLE/jars" -name '*.jar' | wc -l)" -eq 10 ] || fail "jar 数量不足 10"
log "[bundle] 档位=$CHANGE_TIER，本次重编译=${#SVC_LIST[@]} 个，复用当前版本 jar=$jar_reused 个（别名另计）"
# 品牌改造后 systemd(aec-*.service) 的 ExecStart 指向 aec-*.jar，而构建产出的是
# aec-gateway/finance/data/gen/ai.jar（其余服务 jar 名本就与 systemd 一致）。
# 命名不一致会导致 systemd 重启时 "Unable to access jarfile aec-*.jar" 反复失败
# （旧版本目录恰好残留别名才能侥幸启动，一旦换目录即暴露）。此处为全部别名服务
# 同时产出 aec-*.jar，保证 systemd 与 start-all.sh 两条启动路径都命中新版本。
while IFS='|' read -r real alias; do
  cp "$BUNDLE/jars/$real" "$BUNDLE/jars/$alias"
done <<'EOF'
aec-ai.jar|aec-ai.jar
aec-gateway.jar|aec-gateway.jar
aec-finance.jar|aec-finance.jar
aec-data.jar|aec-data.jar
aec-gen.jar|aec-gen.jar
EOF
# 前端 html（从 CI 推送的 dist tar 解压）
# CI 打包命令为 tar -czf aec-ui-dist.tar.gz dist，包内顶层是 dist/ 目录；
# 历史手动包则不带顶层目录。两种格式都兼容：若解压出 html/dist/ 则上移一层，
# 保证 index.html 直接位于 html/ 根，避免前端因多套一层 dist/ 而 404。
mkdir -p "$BUNDLE/html"
tar -xzf "$UI_DIST_TAR" -C "$BUNDLE/html"
if [ -d "$BUNDLE/html/dist" ]; then
  cp -a "$BUNDLE/html/dist/." "$BUNDLE/html/"
  rm -rf "$BUNDLE/html/dist"
  log "[ui] 已剥离 dist/ 顶层目录（兼容 CI artifact 打包格式）"
fi
[ -f "$BUNDLE/html/index.html" ] || fail "前端 dist 解压异常：html/ 下无 index.html"
[ "$(find "$BUNDLE/html" -type f | wc -l)" -gt 100 ] || fail "前端 dist 解压异常（文件数不足）"
# 品牌净化：源码若仍含 aec 品牌域名/标识，构建产物在此统一替换为 aec/aecob（落位：服务器端兜底，防止源码回退）
BRAND_FIXED=0
while IFS= read -r -d '' uif; do
  if grep -qi 'aec' "$uif" 2>/dev/null; then
    sed -i \
      -e 's#photo\.aec\.com#photo.aecob.com#g' \
      -e 's#app\.aec\.com#app.aecob.com#g' \
      -e 's#h5\.aec\.com#h5.aecob.com#g' \
      -e 's#aec-file\.oss-cn-shenzhen\.aliyuncs\.com#aecob-file.oss-cn-shenzhen.aliyuncs.com#g' \
      -e 's#aec_supplier_login_#aec_supplier_login_#g' \
      -e 's#aec-ui#aec-ui#g' \
      "$uif" && BRAND_FIXED=$((BRAND_FIXED+1))
  fi
done < <(find "$BUNDLE/html" -type f \( -name '*.js' -o -name '*.css' -o -name '*.html' \) -print0)
log "[brand] 前端品牌净化完成：修正 $BRAND_FIXED 个文件（aec -> aec/aecob）"
# 部署脚本 / 文档 / 工具
cp -a "$SRC/deploy" "$BUNDLE/deploy"
cp -a "$SRC/docs" "$BUNDLE/docs"
cp -a "$SRC/scripts" "$BUNDLE/scripts"
# 校验清单（排除隐藏文件，与 CI 一致）
( cd "$BUNDLE" && find . -type f ! -name 'SHA256SUMS' ! -name '.*' -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS )
# 发布元数据
FULL_SHA=$(git rev-parse HEAD)
SERVICES_JSON="[]"
if [ "$CHANGE_TIER" = "svc" ] && [ "${#SVC_LIST[@]}" -gt 0 ]; then
  SERVICES_JSON=$(printf '%s\n' "${SVC_LIST[@]}" \
    | python3.11 -c "import sys,json; print(json.dumps([x.strip() for x in sys.stdin if x.strip()]))")
fi
CHANGE_TYPES="local-build:$CHANGE_TIER${SERVICES:+:$SERVICES}"
cat > "$BUNDLE/release.json" <<EOF
{
  "commit": "$FULL_SHA",
  "branch": "main",
  "built_at": "$(date -u +%Y-%m-%dT%H:%M:%SZ)",
  "change_tier": "$CHANGE_TIER",
  "change_types": "$CHANGE_TYPES",
  "services": $SERVICES_JSON,
  "jar_count": 10,
  "files": $(cd "$BUNDLE" && find . -type f ! -name 'SHA256SUMS' ! -name '.*' | wc -l)
}
EOF
log "[bundle] 组装完成: $(du -sh "$BUNDLE" | cut -f1), jar=10"

# ---- 6) 调用 server-deploy.sh（复用验收/回滚/证书） ----
log "[deploy] 调用 server-deploy.sh"
bash "$BUNDLE/deploy/aec-p0/server-deploy.sh" "$BUNDLE" "$ROOT"
log "=== 完成 ==="
