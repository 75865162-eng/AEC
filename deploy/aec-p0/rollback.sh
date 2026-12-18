#!/usr/bin/env bash
# =============================================================================
# 生产端：回滚到上一可用版本（或指定 release SHA）
# =============================================================================
# 用法: rollback.sh [--apply] [target_sha]
#   不带 --apply = 只列出当前版本与回滚候选，做只读校验，不切换。
#   带 --apply   = 实质回滚：把目标 release 目录复制为临时 bundle，复用
#                  server-deploy.sh 完成 校验 → 迁移(幂等) → 原子切换 → 重启 → 验收，
#                  失败时 server-deploy 会自动切回回滚前的版本。
#
# 设计要点:
#   - 不直接改软链：复用已验证的 server-deploy 切换/证书/nginx自愈/验收链路。
#   - 目标 release 目录会被 server-deploy 重建（同 SHA 目录），故先从目录硬链接
#     到临时 bundle（incoming 下，独立于 releases），避免边删边读。
#   - release 目录自带 release.json / SHA256SUMS / deploy 脚本，回滚不依赖 incoming 历史包。
# =============================================================================
set -uo pipefail

APPLY=0
TARGET=""
for a in "$@"; do
  case "$a" in
    --apply) APPLY=1 ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    -*) echo "[FATAL] 未知参数: $a" >&2; exit 1 ;;
    *) TARGET="$a" ;;
  esac
done

ROOT="${ROOT_DIR:-/opt/aec}"
RELEASES="$ROOT/releases"
CURRENT="$ROOT/current"
INCOMING="$ROOT/incoming"

log() { echo "[$(date '+%H:%M:%S')] $*"; }
fail() { echo "[FATAL] $*" >&2; exit 1; }

[ -e "$CURRENT" ] || fail "缺少 $CURRENT"
CUR_TARGET="$(readlink -f "$CURRENT")"
CUR_SHA="$(basename "$CUR_TARGET")"
log "当前版本: $CUR_SHA ($CUR_TARGET)"

valid_release() {
  local d="$1"
  [ -d "$d" ] || return 1
  [ -f "$d/release.json" ] || return 1
  [ -f "$d/SHA256SUMS" ] || return 1
  [ -f "$d/deploy/aec-p0/server-deploy.sh" ] || return 1
  return 0
}

if [ -n "$TARGET" ]; then
  cand="$RELEASES/$TARGET"
  [ -d "$cand" ] || fail "目标版本不存在: $cand"
  valid_release "$cand" || fail "目标版本目录不完整（缺 release.json/SHA256SUMS/server-deploy.sh）: $cand"
  [ "$(basename "$cand")" != "$CUR_SHA" ] || fail "目标版本与当前版本相同: $TARGET"
  TARGET_DIR="$cand"
else
  TARGET_DIR=""
  # 按目录修改时间倒序，取第一个非当前且完整的版本
  while IFS= read -r d; do
    [ -n "$d" ] || continue
    [ "$(basename "$d")" = "$CUR_SHA" ] && continue
    if valid_release "$d"; then TARGET_DIR="$d"; break; fi
  done < <(ls -1dt "$RELEASES"/* 2>/dev/null)
  [ -n "$TARGET_DIR" ] || fail "没有可回滚的历史版本目录（$RELEASES）"
fi

TARGET_SHA="$(basename "$TARGET_DIR")"
log "回滚目标: $TARGET_SHA ($TARGET_DIR)"
log "候选版本（新→旧）:"
ls -1dt "$RELEASES"/* 2>/dev/null | while IFS= read -r d; do
  s="$(basename "$d")"; mark=""
  [ "$s" = "$CUR_SHA" ] && mark=" (当前)"
  [ "$d" = "$TARGET_DIR" ] && mark="$mark (目标)"
  echo "  - $s$mark"
done

if [ "$APPLY" -ne 1 ]; then
  log "[DRY-RUN] 仅校验，未切换；带 --apply 执行回滚"
  exit 0
fi

# 目标 release 目录复制到独立临时 bundle，避免 server-deploy 重建同 SHA 目录时边删边读
mkdir -p "$INCOMING" || fail "无法创建 $INCOMING"
WORK="$(mktemp -d "$INCOMING/rollback-XXXXXX")" || fail "无法创建临时工作目录"
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT
BUNDLE="$WORK/bundle"
mkdir -p "$BUNDLE"
cp -al "$TARGET_DIR"/. "$BUNDLE"/ 2>/dev/null || cp -a "$TARGET_DIR"/. "$BUNDLE"/ || fail "复制目标版本失败"
log "临时回滚 bundle: $BUNDLE"

bash "$BUNDLE/deploy/aec-p0/server-deploy.sh" "$BUNDLE" "$ROOT" 9>&-
RC=$?
if [ "$RC" -eq 0 ]; then
  log "回滚完成: current -> $(readlink -f "$CURRENT")"
  exit 0
fi
echo "[FATAL] 回滚失败（rc=$RC），server-deploy 已尝试自动保护；请检查 $ROOT/logs" >&2
exit "$RC"
