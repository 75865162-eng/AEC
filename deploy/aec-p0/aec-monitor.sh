#!/usr/bin/env bash
# AEC 生产轻量监控/告警（P1-05）
# systemd timer 每分钟执行：服务存活 + Actuator 健康 + 中间件 + 内存/Swap/磁盘 + 备份新鲜度 + Quartz 对账。
# 结果落 /opt/aec/logs/monitor/last.json；异常写 alerts.log；配置了 AEC_ALERT_WEBHOOK 时推送 JSON。
set -uo pipefail

[ -f /opt/aec/config/db.env ] || { echo "missing db.env" >&2; exit 2; }
set -a; . /opt/aec/config/db.env; set +a
[ -f /opt/aec/config/monitor.env ] && { set -a; . /opt/aec/config/monitor.env; set +a; }

LOG_DIR=/opt/aec/logs/monitor
mkdir -p "$LOG_DIR"
STATE_DIR=/var/lib/aec-monitor
mkdir -p "$STATE_DIR"
NOW=$(date '+%Y-%m-%d %H:%M:%S')
FAIL=0
ITEMS=""
add_item() { # key status detail
  local k="$1" s="$2" d="$3"
  ITEMS="${ITEMS}${ITEMS:+,}{\"key\":\"${k}\",\"status\":\"${s}\",\"detail\":\"${d//\"/\\\"}\"}"
  [ "$s" = "FAIL" ] && FAIL=1
  if [ "$s" != "PASS" ]; then
    echo "[$NOW] $s $k: $d" >> "$LOG_DIR/alerts.log"
    alert_once "$k" "$s $k: $d"
  fi
}
alert_once() { # 同项 30 分钟内不重复推送
  local k="$1" msg="$2" f="$STATE_DIR/$1.last"
  local last=0; [ -f "$f" ] && last=$(cat "$f" 2>/dev/null || echo 0)
  local now=$(date +%s)
  if [ $((now - last)) -lt 1800 ]; then return 0; fi
  echo "$now" > "$f"
  if [ -n "${AEC_ALERT_WEBHOOK:-}" ]; then
    curl -s -m 5 -X POST "$AEC_ALERT_WEBHOOK" -H 'Content-Type: application/json' \
      -d "{\"msg_type\":\"text\",\"content\":{\"text\":\"[AEC告警] ${msg}\"}}" >/dev/null 2>&1 || true
  fi
}

# 1) systemd 服务
for svc in gateway admin erp amazon amazon-adv data ai; do
  st=$(systemctl is-active "aec-$svc" 2>/dev/null || true)
  if [ "$st" = "active" ]; then add_item "svc-$svc" PASS "active"; else add_item "svc-$svc" FAIL "$st"; fi
done

# 2) Actuator 健康端点（端口：gateway 8099 / admin 8100 / erp 8101 / amazon 8102 / adv 8103 / data 8104 / ai 8110）
for pair in gateway:8099 admin:8100 erp:8101 amazon:8102 amazon-adv:8103 data:8104 ai:8110; do
  name=${pair%%:*}; port=${pair##*:}
  out=$(curl -s -m 3 -w '\n%{http_code}' "http://127.0.0.1:${port}/actuator/health" 2>/dev/null || true)
  code=$(echo "$out" | tail -1)
  if [ "$code" = "200" ] && echo "$out" | grep -q '"UP"'; then
    add_item "health-$name" PASS "UP"
  else
    add_item "health-$name" FAIL "http=$code"
  fi
done

# 3) Nacos / MySQL / Redis
code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:8848/nacos/v1/console/health/readiness 2>/dev/null || true)
[ "$code" = "200" ] && add_item nacos PASS "readiness 200" || add_item nacos FAIL "http=$code"
mysql_out=$(docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" wm-p0-mysql mysql -uroot -N -e "SELECT 1" 2>/dev/null | tr -d '\r' || true)
[ "$mysql_out" = "1" ] && add_item mysql PASS "select 1 ok" || add_item mysql FAIL "query failed"
redis_out=$(docker exec -e REDISCLI_AUTH="$REDIS_PASSWORD" wm-p0-redis redis-cli PING 2>/dev/null | tr -d '\r' || true)
[ "$redis_out" = "PONG" ] && add_item redis PASS "PONG" || add_item redis FAIL "$redis_out"

# 4) 资源水位
disk=$(df -P / | awk 'NR==2{gsub("%","",$5);print $5}')
[ "${disk:-0}" -ge 90 ] && add_item disk FAIL "${disk}%" || { [ "${disk:-0}" -ge 85 ] && add_item disk WARN "${disk}%" || add_item disk PASS "${disk}%"; }
avail=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)
[ "${avail:-0}" -lt 250 ] && add_item mem FAIL "available=${avail}MB" || { [ "${avail:-0}" -lt 500 ] && add_item mem WARN "available=${avail}MB" || add_item mem PASS "available=${avail}MB"; }
swap_total=$(awk '/SwapTotal/{print int($2/1024)}' /proc/meminfo); swap_free=$(awk '/SwapFree/{print int($2/1024)}' /proc/meminfo)
if [ "${swap_total:-0}" -gt 0 ]; then
  swap_pct=$(( (swap_total - swap_free) * 100 / swap_total ))
  [ "$swap_pct" -ge 90 ] && add_item swap WARN "used=${swap_pct}%" || add_item swap PASS "used=${swap_pct}%"
fi

# 5) 备份新鲜度（最近一次 < 26h）
last_bk=$(ls -1dt /opt/aec/backups/periodic/*/ 2>/dev/null | head -1)
if [ -n "$last_bk" ]; then
  ts=$(basename "$last_bk")
  age=$(( ( $(date +%s) - $(stat -c %Y "$last_bk") ) / 3600 ))
  [ "$age" -le 26 ] && add_item backup PASS "$ts" || add_item backup FAIL "last=${ts} (${age}h)"
else
  add_item backup FAIL "no backup dir"
fi

# 6) 防火墙链仍存在
iptables -S AEC-INPUT >/dev/null 2>&1 && add_item firewall PASS "AEC-INPUT" || add_item firewall FAIL "AEC-INPUT missing"

# 7) Quartz 调度对账：启用任务数 vs 触发器数
q_enabled=$(docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" wm-p0-mysql mysql -uroot -N -e "SELECT COUNT(*) FROM db_admin.t_sys_quartz_task WHERE isdelete=0" 2>/dev/null | tr -d '\r')
q_triggers=$(docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" wm-p0-mysql mysql -uroot -N -e "SELECT COUNT(*) FROM db_quartz.qrtz_triggers" 2>/dev/null | tr -d '\r')
if [ "${q_triggers:-0}" -ge "${q_enabled:-1}" ] 2>/dev/null && [ "${q_triggers:-0}" -gt 0 ]; then
  add_item quartz PASS "tasks=${q_enabled} triggers=${q_triggers}"
else
  add_item quartz FAIL "tasks=${q_enabled} triggers=${q_triggers}"
fi

# 写状态快照
echo "{\"time\":\"$NOW\",\"fail\":$FAIL,\"checks\":[${ITEMS}]}" > "$LOG_DIR/last.json.tmp" && mv "$LOG_DIR/last.json.tmp" "$LOG_DIR/last.json"
exit $FAIL
