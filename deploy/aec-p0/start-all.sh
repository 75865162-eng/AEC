#!/usr/bin/env bash
# 凭据统一来自 /opt/aec/config/db.env（600, root:root）；禁止在脚本内提供默认口令
[ -f /opt/aec/config/db.env ] || { echo "[FATAL] 缺少 /opt/aec/config/db.env，无法读取数据库/Redis 口令" >&2; exit 1; }
set -a; . /opt/aec/config/db.env; set +a
: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未配置}"
: "${REDIS_PASSWORD:?REDIS_PASSWORD 未配置}"
# 启动全部已编译的后端服务（补齐 restore.sh 缺失的 finance/amazon/adv/data）
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
P0="$ROOT/deploy/aec-p0"; WM="$ROOT/aec"
# 【长期默认关闭开关】回退路径同样跳过禁用服务；缺失配置时视为空（全部启动，保持旧行为）。
if [ -f "$P0/svc-enabled.conf" ]; then . "$P0/svc-enabled.conf"; else DISABLED_SVCS=""; svc_is_disabled(){ return 1; }; fi
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64; export JAVA_HOME
mkdir -p /tmp/aec-p0-logs

# 基础设施
cd "$P0" && docker compose up -d >/dev/null 2>&1
for i in $(seq 1 40); do docker exec wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SELECT 1" >/dev/null 2>&1 && break; sleep 1; done
for i in $(seq 1 40); do curl -s -o /dev/null http://127.0.0.1:8848/nacos/v1/console/health/readiness 2>/dev/null && break; sleep 1; done

# 导入 Nacos 配置（原脚本缺失此步，导致 config.* 占位符与数据源 jdbcUrl 无法解析、服务启动即崩）
# 与 deploy.sh step_start 一致：数据源指向宿主映射端口 13306 / Redis 16379
for f in "$WM"/init-config/nacos/DEFAULT_GROUP/aec-*; do
  [ -f "$f" ] || continue
  id="$(basename "$f")"
  # 种子配置中凭据为占位符，导入时用受控 env 值渲染（仓库不放明文口令）
  : "${MYSQL_APP_USER:=aec_app}"
  : "${MYSQL_APP_PASSWORD:?MYSQL_APP_PASSWORD 未配置（db.env）}"
  sed -e 's|mysql.host=localhost|mysql.host=127.0.0.1|' \
      -e 's|mysql.port=3306|mysql.port=13306|' \
      -e "s|\${AEC_MYSQL_APP_USER}|${MYSQL_APP_USER}|g" \
      -e "s|\${AEC_MYSQL_APP_PASSWORD}|${MYSQL_APP_PASSWORD}|g" \
      -e "s|\${AEC_REDIS_PASSWORD}|${REDIS_PASSWORD}|g" \
      "$f" > "/tmp/nacos-$id.yaml"
  if [ "$id" = "aec-common" ]; then
    sed -i -e '/^redis.password=/a redis.port=16379' \
           -e '/^spring.redis.host=/a spring.redis.port= ${redis.port}' "/tmp/nacos-$id.yaml"
  fi
  curl -s -o /dev/null -X POST "http://127.0.0.1:8848/nacos/v1/cs/configs" \
    --data-urlencode "dataId=$id" --data-urlencode "group=DEFAULT_GROUP" \
    --data-urlencode "type=yaml" --data-urlencode "content@/tmp/nacos-$id.yaml"
done
echo "Nacos 配置已导入"

start_jar() {
  local name="$1" jar="$2" match_key="$3"; shift 3
  # 瘦jar模式：用 app-classes/<svc> + app-libs/<svc>/* + start-map.json 的 Start-Class
  # 旧模式：继续用 fat jar（-jar）。以 start-map.json 是否存在自动判断。
  local THIN=0 START_CLASS=""
  if [ -f "$ROOT/start-map.json" ] && [ -d "$ROOT/app-classes/$name" ] && [ -d "$ROOT/app-libs/$name" ]; then
    THIN=1
    START_CLASS=$(python3.11 -c "import json,sys;print(json.load(open('$ROOT/start-map.json')).get('$name',{}).get('start_class',''))" 2>/dev/null || true)
    if [ -z "$START_CLASS" ]; then echo "SKIP $name (start-map无Start-Class)"; return; fi
  fi
  if [ "$THIN" = "0" ] && [ ! -f "$jar" ]; then echo "SKIP $name (无jar)"; return; fi
  if pgrep -f -- "-Daec.instance=$name" >/dev/null 2>&1; then echo "RUN  $name"; return; fi
  # 关键：切换新版本后路径变化，pgrep -Daec.instance 精确匹配是唯一可靠方式（新旧模式统一注入该标记）。
  # 回退：按 jar 文件名(match_key)匹配任意路径 java 进程，兼容首次切换时的旧进程。
  local olds
  olds=$(pgrep -f -- "-Daec.instance=$name" 2>/dev/null || true)
  [ -z "$olds" ] && [ -n "$match_key" ] && olds=$(pgrep -f -- "^/.*/java .*-jar .*${match_key}" 2>/dev/null || true)
  [ -z "$olds" ] && [ -n "$match_key" ] && olds=$(pgrep -f -- "^java .*-jar .*${match_key}" 2>/dev/null || true)
  if [ -n "$olds" ]; then
    echo "STOP $name 旧进程: $olds"
    kill $olds 2>/dev/null || true
    for _ in $(seq 1 15); do
      if pgrep -f -- "-Daec.instance=$name" >/dev/null 2>&1; then sleep 1; else break; fi
    done
  fi
  # 9>&- 关闭从 server-deploy.sh 继承的部署锁 fd，防止 java 长期持有导致下次部署互斥失败
  if [ "$THIN" = "1" ]; then
    nohup "$JAVA_HOME/bin/java" --add-opens java.base/java.lang=ALL-UNNAMED -Xmx480m -XX:+UseSerialGC -XX:MaxMetaspaceSize=180m \
      -Dspring.profiles.active=dev -DNACOS_SERVER_ADDR=127.0.0.1:8848 "-Daec.instance=$name" \
      -cp "$ROOT/app-classes/$name:$ROOT/app-libs/$name/*" "$START_CLASS" "$@" 9>&- > "/tmp/aec-p0-logs/$name.log" 2>&1 &
  else
    nohup "$JAVA_HOME/bin/java" --add-opens java.base/java.lang=ALL-UNNAMED -Xmx480m -XX:+UseSerialGC -XX:MaxMetaspaceSize=180m \
      -Dspring.profiles.active=dev -DNACOS_SERVER_ADDR=127.0.0.1:8848 "-Daec.instance=$name" \
      -jar "$jar" "$@" 9>&- > "/tmp/aec-p0-logs/$name.log" 2>&1 &
  fi
  echo "START $name pid=$!"
}
# CI 产物 jar 位于 $NEW/jars/（jar-scope.sh 产出：aec-gateway.jar / admin-boot.jar / aec-ai.jar ...）。
# 历史 bug：本脚本一直从 $WM/*/target 找 jar，而 CI 部署包并不含 target 目录，
# 导致 start_jar 找不到新 jar 直接 SKIP，服务继续跑旧版本（新 API 永久 404）。
# 修复：优先用 CI 产物 jars/，找不到再回退旧 target 路径（兼容手工部署）。
JARDIR="$ROOT/jars"
jar_for() {
  local name="$1" fallback="$2"
  if [ -f "$JARDIR/$name.jar" ]; then echo "$JARDIR/$name.jar"
  elif [ -f "$fallback" ]; then echo "$fallback"
  else echo ""; fi
}

# 【长期默认关闭】包装器：禁用服务跳过启动。
start_if_enabled() {
  local name="$1"; shift
  if svc_is_disabled "$name"; then echo "[disabled] 跳过 $name"; return 0; fi
  start_jar "$@"
}
start_if_enabled gateway  gateway  "$(jar_for aec-gateway "$WM/aec-gateway/target/aec-gateway.jar")" aec-gateway
start_if_enabled admin    admin    "$(jar_for admin-boot "$WM/aec-admin/admin-boot/target/admin-boot.jar")" admin-boot
start_if_enabled erp      erp      "$(jar_for erp-boot "$WM/aec-erp/erp-boot/target/erp-boot.jar")" erp-boot
start_if_enabled amazon   amazon   "$(jar_for amazon-boot "$WM/aec-amazon/amazon-boot/target/amazon-boot.jar")" amazon-boot
start_if_enabled finance  finance  "$(jar_for aec-finance "$WM/aec-finance/target/aec-finance.jar")" aec-finance
start_if_enabled data     data     "$(jar_for aec-data "$WM/aec-data/target/aec-data.jar")" aec-data
ADV=$(jar_for amazon-adv "$(find "$WM/aec-amazon-adv/amazon-adv-boot/target" -maxdepth 1 -name '*.jar' ! -name original* ! -name '*sources*' 2>/dev/null | head -1)")
[ -n "$ADV" ] && start_if_enabled amazon-adv amazon-adv "$ADV" amazon-adv
QUOTE=$(jar_for quote-boot "$(find "$WM/aec-quote/quote-boot/target" -maxdepth 1 -name '*.jar' ! -name original* 2>/dev/null | head -1)")
[ -n "$QUOTE" ] && start_if_enabled quote quote "$QUOTE" quote-boot
GEN=$(jar_for aec-gen "$(find "$WM/aec-gen/target" -maxdepth 1 -name '*.jar' ! -name original* 2>/dev/null | head -1)")
[ -n "$GEN" ] && start_if_enabled gen gen "$GEN" aec-gen
AIJAR=$(jar_for aec-ai "$(find "$WM/aec-ai/target" -maxdepth 1 -name 'aec-ai-*.jar' ! -name original* 2>/dev/null | head -1)")
[ -f /opt/aec/config/ai.env ] && { set -a; . /opt/aec/config/ai.env; set +a; }
[ -n "$AIJAR" ] && start_jar ai "$AIJAR" aec-ai --ai.persistence=jdbc \
  "--ai.datasource.url=jdbc:mysql://127.0.0.1:13306/db_ai?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai" \
  --ai.datasource.username="${AI_DATASOURCE_USERNAME:?AI_DATASOURCE_USERNAME 未配置}" \
  --ai.datasource.password="${AI_DATASOURCE_PASSWORD:?AI_DATASOURCE_PASSWORD 未配置}"
# 有上限轮询探活：每 2 秒探一次，就绪即返回，不做固定盲等。
# 基础设施与 jar 已按各自实际需要等待；这里只探对外入口（前端 + 登录接口）。
echo "探活中（最多 90s，就绪即返回）..."
ready=0
for i in $(seq 1 45); do
  FE=$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 http://127.0.0.1:8080/ 2>/dev/null || echo 000)
  if [ -n "${ACCEPT_ACCOUNT:-}" ] && [ -n "${ACCEPT_PASSWORD:-}" ]; then
    LG=$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 \
      -X POST http://127.0.0.1:8080/admin/api/v1/auth/login \
      -H 'Content-Type: application/json' \
      -d "{\"account\":\"${ACCEPT_ACCOUNT}\",\"password\":\"${ACCEPT_PASSWORD}\"}" 2>/dev/null || echo 000)
  else
    LG=200
  fi
  if [ "$FE" = "200" ] && { [ "$LG" = "200" ] || [ "$LG" = "000" ]; }; then
    ready=1; echo "入口就绪：前端=$FE 登录=$LG（第 ${i} 次探测）"; break
  fi
  sleep 2
done
if [ "$ready" -ne 1 ]; then
  echo "警告：90s 内入口未就绪（前端=$FE 登录=$LG），请检查日志 /tmp/aec-p0-logs/" >&2
fi
echo "=== 端口探活（辅助信息）==="
for p in 8100 8101 8102 8103 8104 8105; do printf "  %s: %s\n" "$p" "$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:$p/actuator/health 2>/dev/null)"; done
