#!/usr/bin/env bash
# =============================================================================
# 安装 AEC 日志轮转配置（幂等）。生产运维故障恢复专项审计 P0 整改项。
# 用法: sudo -n bash install-logrotate.sh [发布根目录，默认 /opt/aec]
# 动作：把同目录 aec-logrotate.conf 安装到 /etc/logrotate.d/aec（root:root 644），
#       并做一次 debug 校验（不实际切割）。不重启任何服务。
# =============================================================================
set -euo pipefail
ROOT="${1:-/opt/aec}"
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/aec-logrotate.conf"
DST="/etc/logrotate.d/aec"

[ -f "$SRC" ] || { echo "[FATAL] 缺少 $SRC" >&2; exit 1; }
command -v logrotate >/dev/null 2>&1 || { echo "[FATAL] 未安装 logrotate" >&2; exit 1; }

install -o root -g root -m 0644 "$SRC" "$DST"
echo "[logrotate] 已安装 $DST"
chown -R aec:aec "$ROOT/logs" 2>/dev/null || true

echo "[logrotate] debug 校验（仅检查配置，不实际切割）:"
logrotate -d "$DST" 2>&1 | head -40 || true
echo "[logrotate] 完成。首次自动切割由系统 cron/logrotate.timer 触发，无需重启服务。"
