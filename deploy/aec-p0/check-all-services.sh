#!/usr/bin/env bash
# =============================================================================
# 生产统一服务检查：10 个 Java 服务逐项判定，绝不把 active 简化为健康
# =============================================================================
# 用法: check-all-services.sh [--json]
# 状态语义:
#   RUNNING         systemd active + 有 PID + 端口在监听 + （如需注册）Nacos 健康实例>0
#   STOPPED         systemd inactive/failed
#   UNHEALTHY       active 但 auto-restart/activating/无PID/端口未监听
#   NOT_REGISTERED  active+端口正常，但应注册 Nacos 的服务在 prod namespace 健康实例=0
#   NOT_APPLICABLE  设计上不注册 Nacos 的服务（如 ai：内存态、不连库）
#   UNKNOWN         无法判定（权限/工具缺失）
# =============================================================================
set -uo pipefail
JSON=0
[ "${1:-}" = "--json" ] && JSON=1

NACOS_NS="${NACOS_NAMESPACE:-prod}"
NACOS_ADDR="${NACOS_SERVER_ADDR:-127.0.0.1:8848}"
# 服务清单: 名称|systemd unit|端口|是否应注册Nacos|健康路径
# 端口经生产 PID->ss 实测校准（2026-12-05）：data=8104 quote=8105 gen=8107（此前错位已修正）
SERVICES="
gateway|aec-gateway|8099|1|/actuator/health
admin|aec-admin|8100|1|/actuator/health
erp|aec-erp|8101|1|/actuator/health
amazon|aec-amazon|8102|1|/actuator/health
amazon-adv|aec-amazon-adv|8103|1|/actuator/health
finance|aec-finance|8106|1|/actuator/health
data|aec-data|8104|1|/actuator/health
gen|aec-gen|8107|1|/actuator/health
quote|aec-quote|8105|1|/actuator/health
ai|aec-ai|8110|0|/
"
# 注: ai 设计不注册（application.yml 排除 DataSource、persistence=memory）
#     finance 端口 8106 为配置值，崩溃循环时无常驻监听

# Nacos 认证（prod namespace 实测无需认证即可查实例；如启用则注入）
NACOS_TOKEN=""
if [ -n "${NACOS_USERNAME:-}" ] && [ -n "${NACOS_PASSWORD:-}" ]; then
  NACOS_TOKEN=$(curl -s --max-time 3 -X POST "http://$NACOS_ADDR/nacos/v1/auth/login" \
    -d "username=${NACOS_USERNAME}&password=${NACOS_PASSWORD}" 2>/dev/null \
    | python3.11 -c "import sys,json;print(json.load(sys.stdin).get('accessToken',''))" 2>/dev/null || echo "")
fi
nacos_healthy() {
  local svc="$1"
  local url="http://$NACOS_ADDR/nacos/v1/ns/instance/list?serviceName=aec-$svc&namespaceId=$NACOS_NS&groupName=DEFAULT_GROUP"
  [ -n "$NACOS_TOKEN" ] && url="$url&accessToken=$NACOS_TOKEN"
  curl -s --max-time 3 "$url" 2>/dev/null \
    | python3.11 -c "import sys,json;d=json.load(sys.stdin);print(len([h for h in d.get('hosts',[]) if h.get('healthy')]))" 2>/dev/null || echo 0
}

port_listening() {
  local p="$1"
  ss -tln 2>/dev/null | grep -qE "[:.]$p[[:space:]]" && echo 1 || echo 0
}

results=()
while IFS='|' read -r name unit port need_reg health_path; do
  [ -z "$name" ] && continue
  active=$(systemctl is-active "$unit" 2>/dev/null || true); [ -z "$active" ] && active=unknown
  sub=$(systemctl show -p SubState --value "$unit" 2>/dev/null || true); [ -z "$sub" ] && sub=unknown
  pid=$(systemctl show -p MainPID --value "$unit" 2>/dev/null || true); [ -z "$pid" ] && pid=0
  restarts=$(systemctl show -p NRestarts --value "$unit" 2>/dev/null || true); [ -z "$restarts" ] && restarts=0
  listen=$(port_listening "$port")
  status="UNKNOWN"
  # 崩溃循环优先判定：NRestarts 累计过高（>10）即视为反复重启，即便抓取瞬间为 active。
  # 生产 finance 实测 NRestarts=4598（每 8s 重启一次），单次 is-active 会误报 active。
  crash_loop=0
  [ "${restarts:-0}" -gt 10 ] 2>/dev/null && crash_loop=1
  case "$active" in
    inactive|failed) status="STOPPED" ;;
    activating|unknown) status="UNHEALTHY" ;;
    active)
      if [ $crash_loop -eq 1 ] || [ "${pid:-0}" = "0" ] || [ "$sub" != "running" ] || [ "$listen" != "1" ]; then
        status="UNHEALTHY"
      elif [ "$need_reg" = "0" ]; then
        status="NOT_APPLICABLE"
      else
        hc=$(nacos_healthy "$name")
        [ "${hc:-0}" -gt 0 ] 2>/dev/null && status="RUNNING" || status="NOT_REGISTERED"
      fi ;;
  esac
  results+=("$name|$status|$active|$sub|$pid|$port|$listen|$restarts")
done <<< "$SERVICES"

if [ $JSON -eq 1 ]; then
  python3.11 - "${results[@]}" <<'PY'
import sys,json
out=[]
for r in sys.argv[1:]:
    name,status,active,sub,pid,port,listen,restarts=r.split('|')
    out.append({"service":name,"status":status,"systemd":active,"substate":sub,"pid":pid,"port":port,"listening":listen,"restarts":restarts})
print(json.dumps({"generated_at":__import__('datetime').datetime.now().astimezone().isoformat(timespec='seconds'),"services":out},ensure_ascii=False,indent=2))
PY
else
  printf "%-12s %-16s %-10s %-14s %-9s %-6s %s\n" SERVICE STATUS SYSTEMD SUBSTATE PID PORT RESTARTS
  printf "%-12s %-16s %-10s %-14s %-9s %-6s %s\n" ------- ------ ------- -------- --- ---- --------
  for r in "${results[@]}"; do
    IFS='|' read -r name status active sub pid port listen restarts <<< "$r"
    printf "%-12s %-16s %-10s %-14s %-9s %-6s %s\n" "$name" "$status" "$active" "$sub" "$pid" "$port" "$restarts"
  done
  echo
  echo "统计: $(for r in "${results[@]}"; do echo "${r%%|*}"; done >/dev/null; \
    for s in RUNNING UNHEALTHY STOPPED NOT_REGISTERED NOT_APPLICABLE UNKNOWN; do \
      c=$(for r in "${results[@]}"; do [[ "$r" == *"|$s|"* ]] && echo x; done | wc -l); echo -n "$s=$c "; done)"
fi
