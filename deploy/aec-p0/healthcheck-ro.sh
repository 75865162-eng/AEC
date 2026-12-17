#!/usr/bin/env bash
# 凭据统一来自 /opt/aec/config/db.env（600, root:root）；禁止在脚本内提供默认口令
[ -f /opt/aec/config/db.env ] || { echo "[FATAL] 缺少 /opt/aec/config/db.env，无法读取数据库/Redis 口令" >&2; exit 1; }
set -a; . /opt/aec/config/db.env; set +a
: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未配置}"
: "${REDIS_PASSWORD:?REDIS_PASSWORD 未配置}"
# =============================================================================
# AEC ERP 生产只读基础设施健康检查（RO = Read-Only）
# 与 check-all-services.sh（应用级 10 服务状态）互补：本脚本覆盖
# systemd 服务 / Docker 容器 restart+health / Nacos / MySQL / Redis / 前端入口 /
# 资源水位（内存/Swap/磁盘）/ 版本一致性。用途：日常巡检 / 故障初判。
#
# 红线（本脚本绝不执行）：
#   - 不重启服务器/容器/Java 服务（无 reboot / systemctl restart / docker restart）
#   - 不删除文件、不修改配置、不执行数据库写入、不做故障注入
#   - 不把口令放到命令行参数（用 MYSQL_PWD / REDISCLI_AUTH 环境变量传入）
#   - 不输出任何凭证明文
#
# 用法:
#   bash healthcheck-ro.sh                       # 只读巡检（默认口令见下方 env 覆盖）
#   MYSQL_PWD=xxx REDISCLI_AUTH=xxx bash healthcheck-ro.sh
#   sudo -n bash healthcheck-ro.sh               # 含需 root 的项（推荐）
# 退出码: 0=无 FAIL 无 WARN；1=有 FAIL；2=无 FAIL 但有 WARN
# =============================================================================
set -uo pipefail

SERVICES="gateway admin erp amazon amazon-adv finance quote data gen ai"
CONTAINERS="wm-p0-mysql wm-p0-redis wm-p0-nacos wm-p0-nginx"
MYSQL_C="${MYSQL_C:-wm-p0-mysql}"
REDIS_C="${REDIS_C:-wm-p0-redis}"
NACOS="http://127.0.0.1:8848"
SUDO=""
if [ "$(id -u)" -ne 0 ]; then
  sudo -n true 2>/dev/null && SUDO="sudo -n"
fi

# 口令：仅通过环境变量读取，绝不写进命令行。默认值与仓库其他脚本一致（本地 dev 口令）。
MYSQL_PWD="${MYSQL_PWD:-$MYSQL_ROOT_PASSWORD}"; export MYSQL_PWD
REDISCLI_AUTH="${REDISCLI_AUTH:-$REDIS_PASSWORD}"; export REDISCLI_AUTH

FAIL=0; WARN=0
pass(){ printf '  [PASS] %s\n' "$*"; }
fail(){ printf '  [FAIL] %s\n' "$*"; FAIL=$((FAIL+1)); }
warn(){ printf '  [WARN] %s\n' "$*"; WARN=$((WARN+1)); }
info(){ printf '         %s\n' "$*"; }
sec(){ printf '\n===== %s =====\n' "$*"; }

sec "1. systemd 服务（10 个）"
for s in $SERVICES; do
  active=$(systemctl is-active "aec-$s.service" 2>/dev/null || echo unknown)
  enabled=$(systemctl is-enabled "aec-$s.service" 2>/dev/null || echo unknown)
  restarts=$(systemctl show -p NRestarts --value "aec-$s.service" 2>/dev/null || echo '?')
  if [ "$active" = "active" ] && [ "${restarts:-0}" -le 10 ] 2>/dev/null; then
    pass "aec-$s active (enabled=$enabled, NRestarts=$restarts)"
  elif [ "$active" = "active" ]; then
    warn "aec-$s active 但 NRestarts=$restarts 偏高（疑似崩溃循环）"
  else
    fail "aec-$s 非 active: $active"
  fi
done

sec "2. Docker 容器（4 个）"
for c in $CONTAINERS; do
  status=$($SUDO docker inspect "$c" --format '{{.State.Status}}' 2>/dev/null || echo missing)
  policy=$($SUDO docker inspect "$c" --format '{{.HostConfig.RestartPolicy.Name}}' 2>/dev/null || echo '?')
  health=$($SUDO docker inspect "$c" --format '{{if .Config.Healthcheck}}SET{{else}}NONE{{end}}' 2>/dev/null || echo '?')
  if [ "$status" = "running" ]; then pass "$c running (restart=$policy, healthcheck=$health)"
  else fail "$c 非 running: $status"; fi
  [ "${health:-}" = "NONE" ] && warn "$c 无容器健康检查（compose 声明可能未应用到运行容器）"
done

sec "3. Nacos 健康 + 服务注册（prod namespace）"
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$NACOS/nacos/v1/console/health/readiness" 2>/dev/null || echo 000)
[ "$code" = "200" ] && pass "Nacos readiness=200" || fail "Nacos readiness=$code"
for s in aec-admin aec-gateway aec-gen; do
  n=$(curl -s --max-time 5 "$NACOS/nacos/v1/ns/instance/list?serviceName=$s&namespaceId=prod&groupName=DEFAULT_GROUP" 2>/dev/null \
      | python3 -c "import sys,json; d=json.load(sys.stdin); print(len([h for h in d.get('hosts',[]) if h.get('healthy')]))" 2>/dev/null || echo 0)
  [ "${n:-0}" -gt 0 ] 2>/dev/null && pass "$s 健康实例=$n" || fail "$s 无健康实例"
done

sec "4. MySQL 连接与容量"
if $SUDO docker exec "$MYSQL_C" mysqladmin ping -h localhost 2>/dev/null | grep -q alive; then pass "MySQL ping=alive"
else fail "MySQL ping 失败"; fi
conns=$($SUDO docker exec "$MYSQL_C" mysql -uroot -N -e "SHOW STATUS LIKE 'Threads_connected'" 2>/dev/null | awk '{print $2}')
maxc=$($SUDO docker exec "$MYSQL_C" mysql -uroot -N -e "SHOW VARIABLES LIKE 'max_connections'" 2>/dev/null | awk '{print $2}')
info "当前连接=${conns:-?} / max_connections=${maxc:-?}"
[ -n "${conns:-}" ] && [ -n "${maxc:-}" ] && [ "$conns" -lt "$maxc" ] && pass "连接数未达上限" || fail "连接数无法确认或已达上限"

sec "5. Redis 存活"
if $SUDO docker exec "$REDIS_C" redis-cli PING 2>/dev/null | grep -q PONG; then pass "Redis PONG"
else fail "Redis 未响应"; fi

sec "6. 前端入口"
for u in "http://127.0.0.1:8080/" "https://127.0.0.1:443/"; do
  code=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 8 "$u" 2>/dev/null || echo 000)
  [ "$code" = "200" ] && pass "入口 $u = $code" || warn "入口 $u = $code（非200需人工确认）"
done

sec "7. 资源水位（内存/Swap/磁盘）"
mem_avail=$(free -m | awk '/^Mem:/{print $7}')
sw_used=$(free -m | awk '/^Swap:/{print $3}')
info "可用内存=${mem_avail:-?}MB  已用Swap=${sw_used:-?}MB"
[ "${mem_avail:-0}" -lt 1024 ] && warn "可用内存 < 1GB，内存吃紧" || pass "可用内存充足"
[ "${sw_used:-0}" -gt 0 ] && warn "Swap 已使用 ${sw_used}MB（存在内存压力）" || pass "Swap 未使用"
disk_use=$(df -P / | awk 'NR==2{gsub("%","",$5);print $5}')
info "根分区使用率=${disk_use:-?}%"
[ "${disk_use:-0}" -ge 85 ] && warn "磁盘使用率 >=85%" || pass "磁盘使用率正常"

sec "8. 版本一致性（current 软链）"
cur=$($SUDO readlink -f /opt/aec/current 2>/dev/null || echo none)
info "current -> $cur"
logdirs=$($SUDO ls -d /opt/aec/logs/releases/* 2>/dev/null | wc -l)
info "日志版本目录数量=$logdirs（历史目录应定期清理）"

sec "汇总"
printf '  FAIL=%d WARN=%d\n' "$FAIL" "$WARN"
[ "$FAIL" -gt 0 ] && exit 1
[ "$WARN" -gt 0 ] && exit 2
exit 0
