#!/usr/bin/env bash
# =============================================================================
# 调度器自愈 + 门禁：部署重启后确保 Quartz 定时任务自动重建并注册成功。
# 由 server-deploy.sh 在 health 验收之后、acceptance.sh 之前调用。
#
# 背景（根因）：SystemSchedulerServiceImpl.insertTask 曾用 target=service.name 精确
# 匹配，target='#' 的 AEC-SYNC-* 编排任务全部被过滤；admin 启动 deleteAll 后 insert 0
# 条 → 调度器 0 任务，所有定时任务不再自动运行。代码层已修复 target 过滤 + 幂等对账；
# 本脚本作为部署层兜底：无论服务是否已自注册，都主动触发一次 refresh 并校验结果。
#
# 幂等：refresh 接口内部“只补缺失 + 清理陈旧”，重复调用安全。
# 失败不阻断部署（已部署的代码本身正确），但输出 FAIL 让验收报告可见、可告警。
# =============================================================================
set -u
HOST="${ACCEPT_HOST:-127.0.0.1:8080}"
ACCOUNT="${ACCEPT_ACCOUNT:-1}"
PASSWORD="${ACCEPT_PASSWORD:-1}"

result() { echo "RESULT|$1|$2|$3"; }

log() { echo "[selfheal][$(date '+%H:%M:%S')] $*" >&2; }

# 1) 登录拿 session（服务重启后 Shiro 就绪可能滞后，重试）
SESSION=""
for attempt in $(seq 1 8); do
  LOGIN_JSON=$(curl -s --max-time 8 -X POST "$HOST/admin/api/v1/auth/login" \
    -H 'Content-Type: application/json' \
    -d "{\"account\":\"$ACCOUNT\",\"password\":\"$PASSWORD\"}" 2>/dev/null)
  SESSION=$(echo "$LOGIN_JSON" | python3.11 -c \
    "import sys,json; d=json.load(sys.stdin); print((d.get('data') or {}).get('session') or '')" 2>/dev/null)
  [ -n "$SESSION" ] && break
  sleep 4
done
if [ -z "$SESSION" ]; then
  result "quartz_selfheal" FAIL "登录失败,无法触发refresh(重试${attempt}次)"
  exit 0
fi
log "取得 session(重试${attempt}次)"

# 2) 触发调度器对账重建（GET，内部幂等）
RCODE=$(curl -s -o /tmp/quartz-refresh-resp.json -w '%{http_code}' --max-time 60 \
  "$HOST/admin/api/v1/task/refresh" -H "jsessionid: $SESSION" 2>/dev/null || echo 000)
log "refresh HTTP=$RCODE resp=$(head -c 200 /tmp/quartz-refresh-resp.json 2>/dev/null)"
rm -f /tmp/quartz-refresh-resp.json

# 3) 校验调度器：任务数>0 且 3 条关键编排任务在列
read -r TRIG ORDER_OK REPL_OK FCST_OK <<< "$(
  docker exec wm-p0-mysql mysql -uroot -p123456 db_quartz -N -e \
    "SELECT COUNT(*), \
       SUM(TRIGGER_NAME='AEC-SYNC-ORDER'), \
       SUM(TRIGGER_NAME='AEC-SYNC-REPLENISH-CALC'), \
       SUM(TRIGGER_NAME='AEC-SYNC-FORECAST-RECALC') \
     FROM qrtz_triggers" 2>/dev/null | tr '\t' ' '
)"
TRIG="${TRIG:-0}"; ORDER_OK="${ORDER_OK:-0}"; REPL_OK="${REPL_OK:-0}"; FCST_OK="${FCST_OK:-0}"

if [ "${TRIG:-0}" -gt 0 ] 2>/dev/null \
   && [ "${ORDER_OK:-0}" -ge 1 ] 2>/dev/null \
   && [ "${REPL_OK:-0}" -ge 1 ] 2>/dev/null \
   && [ "${FCST_OK:-0}" -ge 1 ] 2>/dev/null; then
  result "quartz_selfheal" PASS "调度器任务=$TRIG, 订单/补货/预测重算三条编排任务均在列"
else
  result "quartz_selfheal" FAIL "调度器任务=$TRIG, 订单=$ORDER_OK 补货=$REPL_OK 预测=$FCST_OK (refresh HTTP=$RCODE)"
fi
