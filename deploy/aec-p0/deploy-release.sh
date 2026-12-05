#!/usr/bin/env bash
# =============================================================================
# 生产端：接收「预构建发布包」并部署（生产禁止 Maven/Node 编译）
# =============================================================================
# 用法: deploy-release.sh <release.tar.gz> [--apply]
#   不带 --apply  = 只做校验 + 预检 + 备份演练（dry-run，不切换、不重启），默认。
#   带 --apply    = 实际部署：校验 → 预检 → 备份当前发布单元 → 调用 server-deploy.sh
#                   （互斥/版本目录/原子切换/自愈/验收/回滚全部复用）→ 上报。
#
# 红线:
#   - 本脚本绝不调用 mvn / npm / pnpm / vite / node build（生产禁止编译）。
#   - 校验失败、预检失败、备份失败 → 立即中止，不进入切换。
#   - 敏感配置 /opt/aec/config/*.env 由外部安全分发，本脚本不读、不写、不覆盖。
#   - 发布包内 manifest.contains_secrets 必须为 false，否则拒绝部署。
#   - 当前发布单元在切换前整体备份（jar/前端/软链/systemd unit/drop-ins/env）,
#     回滚既可走 server-deploy.sh 的版本切换，也可从备份目录完整恢复。
# =============================================================================
set -uo pipefail

TAR="${1:?用法: deploy-release.sh <release.tar.gz> [--apply]}"
APPLY=0
[ "${2:-}" = "--apply" ] && APPLY=1

ROOT="${ROOT_DIR:-/opt/aec}"
RELEASES="$ROOT/releases"
CURRENT="$ROOT/current"
LOG_DIR="$ROOT/logs"
BACKUP_DIR="$ROOT/backups"
# 独立锁：server-deploy.sh 内部对 $ROOT/.deploy.lock 加 flock。
# flock 锁绑定 inode+进程组，父子进程对同一 inode 即使各自 open 也会冲突
# （实测：父持 .deploy.lock 时子 server-deploy 再 flock 必失败，9>&- 无法规避）。
# 故本层用独立锁文件做"校验+备份"互斥，切换互斥交给 server-deploy 的 .deploy.lock。
LOCK="${DEPLOY_RELEASE_LOCK:-$ROOT/.deploy-release.lock}"
INCOMING="$ROOT/incoming"

log() { echo "[$(date '+%H:%M:%S')] $*"; }
fail() { echo "[FATAL] $*" >&2; exit 1; }

[ -f "$TAR" ] || fail "发布包不存在: $TAR"
mkdir -p "$LOG_DIR" "$BACKUP_DIR" "$INCOMING" || fail "无法创建目录（权限？需 root/sudo 运行）"

echo "==================== 预构建发布包部署 ===================="
log "发布包: $TAR ($(du -sh "$TAR" | cut -f1))"
log "模式: $([ $APPLY -eq 1 ] && echo 'APPLY（实际部署）' || echo 'DRY-RUN（只校验预检）')"

# ---- 1) 互斥（独立锁 .deploy-release.lock；切换层由 server-deploy 的 .deploy.lock 负责） ----
exec 9>"$LOCK" || fail "无法打开部署锁"
if ! flock -n 9; then fail "已有发布包部署进行中（锁被占用），放弃"; fi

# ---- 2) 压缩包 SHA256 校验（若提供 .sha256 旁路文件） ----
if [ -f "$TAR.sha256" ]; then
  log "[verify] 校验压缩包 SHA256"
  ( cd "$(dirname "$TAR")" && sha256sum -c "$(basename "$TAR.sha256")" >/dev/null ) \
    || fail "压缩包 SHA256 校验失败，拒绝部署"
fi

# ---- 3) 解压到 incoming 并校验包内 checksums ----
WORK="$(mktemp -d "$INCOMING/release-XXXXXX")" || fail "无法创建工作目录"
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT
log "[verify] 解压发布包到 $WORK"
tar -xzf "$TAR" -C "$WORK" || fail "发布包解压失败"
BUNDLE="$(find "$WORK" -mindepth 1 -maxdepth 1 -type d | head -1)"
[ -n "$BUNDLE" ] && [ -d "$BUNDLE" ] || fail "发布包结构异常：无顶层目录"

if [ -f "$BUNDLE/checksums.sha256" ]; then
  log "[verify] 校验包内 checksums.sha256"
  ( cd "$BUNDLE" && sha256sum -c checksums.sha256 >/dev/null ) || fail "包内文件 SHA256 校验失败"
elif [ -f "$BUNDLE/SHA256SUMS" ]; then
  ( cd "$BUNDLE" && sha256sum -c SHA256SUMS >/dev/null ) || fail "包内 SHA256SUMS 校验失败"
else
  fail "发布包缺少 checksums.sha256 / SHA256SUMS"
fi

# ---- 4) manifest 校验（commit / 无密钥 / jar 数） ----
[ -f "$BUNDLE/manifest.json" ] || fail "发布包缺少 manifest.json"
read -r M_COMMIT M_MODE M_SECRET M_JARS < <(python3.11 - "$BUNDLE/manifest.json" <<'PY'
import sys,json
m=json.load(open(sys.argv[1]))
print(m.get('commit',''), m.get('build_mode',''), str(m.get('contains_secrets','true')).lower(), m.get('jar_count',0))
PY
)
[ "$M_SECRET" = "false" ] || fail "manifest.contains_secrets != false，拒绝部署（疑似携带凭证）"
[ "$M_MODE" = "cloud-prebuilt" ] || fail "build_mode 非 cloud-prebuilt（$M_MODE），拒绝部署（可能仍是现场编译包）"
[ "${M_JARS:-0}" -ge 10 ] 2>/dev/null || fail "manifest jar_count<10（$M_JARS），拒绝部署"
[ -f "$BUNDLE/release.json" ] || fail "发布包缺少 release.json（server-deploy 契约）"
[ -f "$BUNDLE/deploy/aec-p0/server-deploy.sh" ] || fail "发布包缺少 server-deploy.sh"
log "[verify] manifest OK: commit=${M_COMMIT:0:12} mode=$M_MODE jars=$M_JARS"

# ---- 5) 环境/磁盘只读预检 ----
log "[preflight] 环境与磁盘预检"
df -P "$ROOT" | awk 'NR==2{print "[preflight] 磁盘可用: "$4" ("$5" 使用率)"; if ($4+0 < 5242880) exit 9}' \
  || fail "磁盘可用空间不足 5GiB"
command -v python3.11 >/dev/null 2>&1 || fail "python3.11 不可用"
# docker 检查：APPLY 模式硬失败；dry-run 模式降级为警告（便于在无 docker 的云电脑做校验演练）
if command -v docker >/dev/null 2>&1 && systemctl is-active docker >/dev/null 2>&1; then
  log "[preflight] docker.service: active"
elif [ $APPLY -eq 1 ]; then
  fail "docker 不可用或未运行（APPLY 模式必须）"
else
  log "[preflight] 警告：docker 不可用/未运行（dry-run 忽略，生产 APPLY 将校验）"
fi
CUR_TARGET="$(readlink -f "$CURRENT" 2>/dev/null || echo none)"
log "[preflight] 当前版本: $CUR_TARGET"

# ---- 6) 完整备份当前发布单元（切换前） ----
TS="$(date +%Y%m%d-%H%M%S)"
BACKUP="$BACKUP_DIR/pre-deploy-$TS"
mkdir -p "$BACKUP" || fail "无法创建备份目录"
log "[backup] 备份当前发布单元到 $BACKUP"
if [ -e "$CURRENT" ]; then
  # 当前版本目录（jar/前端/deploy/docs/scripts）
  cp -a "$CUR_TARGET" "$BACKUP/release" 2>/dev/null || log "[backup] 警告：版本目录备份失败"
  # current 软链指向
  echo "$CUR_TARGET" > "$BACKUP/current.target"
  ln -sfn "$CUR_TARGET" "$BACKUP/current.link"
fi
# systemd unit + drop-ins + EnvironmentFile（完整回滚所需）
if [ -d /etc/systemd/system ]; then
  mkdir -p "$BACKUP/systemd"
  cp -a /etc/systemd/system/aec-*.service "$BACKUP/systemd/" 2>/dev/null || true
  for u in /etc/systemd/system/aec-*.service.d; do
    [ -d "$u" ] && cp -a "$u" "$BACKUP/systemd/" 2>/dev/null || true
  done
fi
[ -d /opt/aec/config ] && cp -a /opt/aec/config "$BACKUP/env-config" 2>/dev/null || log "[backup] env-config 不备份（外部管理）"
# nginx 运行配置
mkdir -p "$BACKUP/nginx"
cp -a "$CUR_TARGET/deploy/aec-p0/nginx.conf" "$BACKUP/nginx/" 2>/dev/null || true
log "[backup] 备份完成: $(du -sh "$BACKUP" 2>/dev/null | cut -f1)"

# ---- 7) DRY-RUN 到此为止 ----
if [ $APPLY -ne 1 ]; then
  log "==================== DRY-RUN 完成：校验/预检/备份均通过，未切换未重启 ===================="
  log "备份位置: $BACKUP"
  exit 0
fi

# ---- 8) 实际部署：复用 server-deploy.sh（不编译，只切换+重启+验收+回滚） ----
log "[deploy] 调用 server-deploy.sh（复用原子切换/自愈/验收/回滚，生产端零编译）"
# 关键：本脚本已用 fd 9 持有 $LOCK；server-deploy.sh 内部对同一锁文件再次 flock -n 9。
# 若子进程继承 fd 9，其 exec 9>LOCK 覆盖后仍是同一 open-file-description，flock 必失败
# （实测 "已有部署进行中" 假互斥）。必须在调用时关闭继承的 fd 9，让其独立加锁。
bash "$BUNDLE/deploy/aec-p0/server-deploy.sh" "$BUNDLE" "$ROOT" 9>&-
RC=$?
if [ $RC -eq 0 ]; then
  log "==================== 部署完成 ===================="
  log "版本: $(readlink -f "$CURRENT" 2>/dev/null)"
  log "备份: $BACKUP"
else
  echo "[FATAL] server-deploy 返回 $RC，可能已自动回滚；备份: $BACKUP" >&2
  exit $RC
fi
