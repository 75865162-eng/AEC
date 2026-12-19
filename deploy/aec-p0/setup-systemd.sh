#!/usr/bin/env bash
# 生成并安装 10 个 AEC Java 服务的 systemd unit（优雅停止 + 失败自重启 + prod + 非root + Nacos认证 + 口令脱敏）
# 用法: setup-systemd.sh <发布根目录，默认 /opt/aec>
#   setup-systemd.sh /opt/aec
# 说明:
#   - ExecStart 指向 current 软链下的 jar，配合 server-deploy.sh 原子切换实现版本升级。
#   - ExecStop 用 SIGTERM，给服务 30 秒优雅退出，超时 systemd 自动 KILL。
#   - Restart=on-failure 失败自启；RestartSec=5 避免频繁重启风暴。
#   - 不再使用 nohup + pgrep，进程由 systemd 统一管理。
#   - 【生产整改 2026-12-03】统一 prod profile / 非root用户 aec / Nacos认证凭据外置 / aec-ai口令外置 / 差异化JVM / systemd安全选项。
set -euo pipefail

ROOT="${1:-/opt/aec}"
CURRENT="$ROOT/current"
# 【长期默认关闭开关】统一从 svc-enabled.conf 读取禁用服务清单；缺失时视为空（全部启用，保持旧行为）。
P0_DIR="$(cd "$(dirname "$0")" && pwd)"
if [ -f "$P0_DIR/svc-enabled.conf" ]; then . "$P0_DIR/svc-enabled.conf"; else DISABLED_SVCS=""; svc_is_disabled(){ return 1; }; fi
UNIT_DIR="/etc/systemd/system"
LOGS="$ROOT/logs"
CONFIG_DIR="$ROOT/config"
RUN_USER="aec"
mkdir -p "$LOGS"
# 【日志版本隔离 2026-12-04】systemd stdout/stderr 写入「版本目录」，避免新旧版本
# 与临时诊断进程混写同一 /opt/aec/logs/<svc>.log（实测 admin.err.log 累积 1.9MB 混杂）。
# 版本号取 current 软链解析结果；jar 内部 logback 的 logs/aec-<svc>/ 相对 WorkingDirectory
# 已随 current 天然隔离，此处只隔离 systemd 接管的 stdout/stderr。
RELEASE_HASH="$(basename "$(readlink -f "$CURRENT" 2>/dev/null || echo "$CURRENT")" 2>/dev/null)"
[ -z "$RELEASE_HASH" ] && RELEASE_HASH="unknown"
SVC_LOG_DIR="$LOGS/releases/$RELEASE_HASH"
mkdir -p "$SVC_LOG_DIR"
chown -R aec:aec "$SVC_LOG_DIR" 2>/dev/null || true
chmod -R 775 "$SVC_LOG_DIR" 2>/dev/null || true

# 服务清单：名称 | jar 相对路径 | JVM参数 | 额外应用参数
# 文档API(文档API菜单 iframe /swagger-ui/index.html)：springdoc 公共默认关闭由 SwaggerDocsDefaultsPostProcessor
# 以最低优先级属性源注入，但本地 bootstrap-prod.yml 实测无法覆盖（被 Bootstrap 传递次序压过）；
# 仅 JVM 系统属性 -Dspringdoc.api-docs.enabled=true 稳定生效，故仅 admin/erp/amazon 三服务显式开启。
# 【2026-12-05 内存整改】原参数 Xmx 总和 6.1G + Metaspace 上限 2.25G ≈ 8.35G，
# 超过生产物理内存 7.5G，实测 Swap 用满 1.7G/1.9G、available 仅 ~600MB（运维故障恢复专项审计 FAIL 项）。
# 保守下调：Xmx 总和降至约 4.3G、Metaspace 上限约 1.8G，为 OS + 4 个容器（MySQL buffer pool 512M 等）
# 及堆外/线程栈留出余量。按实测 RSS 差异化分配：
#   amazon/amazon-adv 640m；admin/erp 512m；其余 384m；ai 256m。
# 注意：本改动仅影响下次执行 setup-systemd.sh 生成的 unit（即下次部署生效），不改当前运行进程。
# 风险：业务峰值堆需求可能被压低；部署后需观察 GC 频率/FullGC/OOM 及 RSS/Swap 水位，
#       若某服务出现 OOM 或频繁 FullGC，单独回调该服务 Xmx（不要整体回退）。
# JVM_OPTS 无值时兜底同步下调。
SERVICES=(
"gateway|jars/aec-gateway.jar|-Xms192m -Xmx384m -XX:MaxMetaspaceSize=160m -XX:MaxRAMPercentage=0||"
"admin|jars/admin-boot.jar|-Xms256m -Xmx512m -XX:MaxMetaspaceSize=192m -Dspringdoc.api-docs.enabled=true -Dspringdoc.swagger-ui.enabled=true||"
"erp|jars/erp-boot.jar|-Xms256m -Xmx512m -XX:MaxMetaspaceSize=192m -Dspringdoc.api-docs.enabled=true -Dspringdoc.swagger-ui.enabled=true||"
"amazon|jars/amazon-boot.jar|-Xms320m -Xmx640m -XX:MaxMetaspaceSize=224m -XX:+UseG1GC -Dspringdoc.api-docs.enabled=true -Dspringdoc.swagger-ui.enabled=true||"
"amazon-adv|jars/amazon-adv-boot.jar|-Xms320m -Xmx640m -XX:MaxMetaspaceSize=224m -XX:+UseG1GC||"
"finance|jars/aec-finance.jar|-Xms192m -Xmx384m -XX:MaxMetaspaceSize=160m||"
"data|jars/aec-data.jar|-Xms192m -Xmx384m -XX:MaxMetaspaceSize=160m||"
"gen|jars/aec-gen.jar|-Xms192m -Xmx384m -XX:MaxMetaspaceSize=160m||"
"quote|jars/quote-boot.jar|-Xms192m -Xmx384m -XX:MaxMetaspaceSize=160m||"
# aec-ai 口令不进命令行：由 config/ai.env 的 AI_DATASOURCE_PASSWORD 注入（JdbcAutoConfiguration 用 env.getProperty 读取）
"ai|jars/aec-ai.jar|-Xms128m -Xmx256m -XX:MaxMetaspaceSize=160m|--server.port=8110 --ai.persistence=jdbc"
)

# 运行时必须为 JDK17（jar 为 JDK17 字节码）。
JAVA_HOME_BIN=/usr/lib/jvm/java-17-openjdk-amd64/bin/java

# 【JDK17 强封装修复 2026-12-05】统一注入 --add-opens java.base/java.lang=ALL-UNNAMED。
# 根因：SP-API 的 LWAException 继承 Throwable，Feign/Jackson 跨服务传递该异常时需
# 反射写 Throwable.detailMessage 私有字段；JDK17 默认未向 unnamed module 开放 java.lang，
# 抛 InaccessibleObjectException，导致 14 个 Amazon 数据页（商品分析/订单/报表/店铺利润等）
# 返回 400 "Could not read JSON: Invalid type definition for type LWAException"。
# 证据：生产失败响应原文 + 本机 JDK17 最小复现（加此参数后异常消失）。
# 该参数对所有 JVM 无害，统一注入覆盖全部 10 个服务（含 amazon/amazon-adv/finance/data）。
COMMON_JVM_OPTS="--add-opens java.base/java.lang=ALL-UNNAMED -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai"

# 【生产整改 2026-12-03】目录属主为 aec（服务运行用户），部署由 sudo 执行后生成的
# 文件会变成 root:root。此处在写 unit 前把关键目录属主统一归一到 aec，保证后续
# 服务以 aec 用户可写日志/上传/配置读取。幂等。
if id -u aec >/dev/null 2>&1; then
  chown -R aec:aec "$LOGS" "$CURRENT/jars/logs" 2>/dev/null || true
  chmod 775 "$LOGS" 2>/dev/null || true
  # logback 文件日志写 /logs/aec-<svc>/（不在 $LOGS 下），是 aec 用户启动的关键坑。
  # 必须按服务清单逐个 mkdir（finance/gen 等目录可能不存在），再授权。
  for svc in gateway admin erp amazon amazon-adv finance data gen quote ai; do
    mkdir -p "/logs/aec-$svc" 2>/dev/null || true
    chown -R aec:aec "/logs/aec-$svc" 2>/dev/null || true
    chmod -R 775 "/logs/aec-$svc" 2>/dev/null || true
    # 【2026-12-04 修复】gen/finance 的 logback.xml 用相对路径 logs/aec-<svc>，
    # 基于 WorkingDirectory=$CURRENT/jars 解析为 $CURRENT/jars/logs/aec-<svc>/。
    # 该目录在新版本 jar 目录里不存在会导致 logback FileAppender 启动失败 →
    # 服务 auto-restart 循环 → 相关 API 503（本次实测 gen/finance 各重启 55+ 次）。
    # 每个新版本部署时按服务幂等预建并授权，根治此问题。
    mkdir -p "$CURRENT/jars/logs/aec-$svc" 2>/dev/null || true
    chown -R aec:aec "$CURRENT/jars/logs/aec-$svc" 2>/dev/null || true
    chmod -R 775 "$CURRENT/jars/logs/aec-$svc" 2>/dev/null || true
  done
  [ -d "$CURRENT/jars/logs" ] && chown -R aec:aec "$CURRENT/jars/logs" 2>/dev/null || true
  [ -d /data/aec-files ] && chown -R aec:aec /data/aec-files 2>/dev/null && chmod -R 775 /data/aec-files 2>/dev/null || true
  [ -f "$CONFIG_DIR/nacos.env" ] && chown aec:aec "$CONFIG_DIR/nacos.env" && chmod 600 "$CONFIG_DIR/nacos.env" || true
  [ -f "$CONFIG_DIR/ai.env" ] && chown aec:aec "$CONFIG_DIR/ai.env" && chmod 600 "$CONFIG_DIR/ai.env" || true
fi
[ -x "$JAVA_HOME_BIN" ] || { echo "[FATAL] 未找到 JDK17: $JAVA_HOME_BIN" >&2; exit 1; }

# 认证与安全凭据配置文件（由部署流程预置，600 aec:aec）
NACOS_ENV="$CONFIG_DIR/nacos.env"
AI_ENV="$CONFIG_DIR/ai.env"

# 【瘦 jar + 硬链接去重 2026-12-05】自动判断发布包模式：
#   新模式：bundle 含 app-classes/<svc> + app-libs/<svc> + start-map.json，启动用 -cp；
#   旧模式：仅 jars/*.jar（fat jar 兼容/回退），启动用 -jar。
# 判断依据：start-map.json 是否存在（随版本目录切换，current 软链指向哪个版本即用哪个模式）。
START_MAP="$CURRENT/start-map.json"
THIN_MODE=0
declare -A SVC_START_CLASS
if [ -f "$START_MAP" ]; then
  THIN_MODE=1
  while IFS='|' read -r sc jar; do
    [ -n "$sc" ] && SVC_START_CLASS["$jar"]="$sc"
  done < <(python3.11 - "$START_MAP" <<'PY'
import sys,json
m=json.load(open(sys.argv[1]))
for svc,meta in m.items():
    print(meta.get('start_class',''), meta.get('jar',''), sep='|')
PY
  )
  # 用解析出的服务数，而非 JSON 行数（start-map.json 每服务占多行，wc -l 会误报，如 10 服务显示 41）
  echo "[systemd] 瘦jar模式(-cp): start-map=${#SVC_START_CLASS[@]} 服务"
else
  echo "[systemd] fat jar 兼容模式(-jar): 未发现 start-map.json"
fi

echo "[systemd] 生成 unit，jar 根目录: $CURRENT/jars，运行用户: $RUN_USER，profile: prod"

for entry in "${SERVICES[@]}"; do
  IFS='|' read -r name jar jvm app <<< "$entry"
  # 【长期默认关闭】禁用服务不生成 unit；清除历史 unit/override 并 stop+disable，避免旧自启残留。
  if svc_is_disabled "$name"; then
    echo "  [disabled] $name：跳过 unit 生成，并停止+取消开机自启"
    systemctl stop "aec-$name" >/dev/null 2>&1 || true
    systemctl disable "aec-$name" >/dev/null 2>&1 || true
    rm -f "$UNIT_DIR/aec-$name.service"
    rm -rf "$UNIT_DIR/aec-$name.service.d"
    continue
  fi
  JVM_OPTS="${jvm:-}"
  [ -z "$JVM_OPTS" ] && JVM_OPTS="-Xms192m -Xmx384m -XX:MaxMetaspaceSize=160m"
  unit="$UNIT_DIR/aec-$name.service"
  # -Daec.instance=$name：统一进程身份标记，供 start-all.sh / 巡检按服务精确识别与停服。
  # 瘦jar模式用 -cp 指向解压后的 classes + 独立 lib 目录；fat jar 模式维持 -jar（兼容/回退）。
  # 注意：EXEC_CMD 必须在 heredoc 之前计算，heredoc 内的 shell 语法是字面文本不会执行。
  if [ "$THIN_MODE" = "1" ]; then
    # SERVICES 的 $jar 形如 "jars/admin-boot.jar"，start-map.json 键是 "admin-boot.jar"（无前缀），取 basename 匹配。
    START_CLASS="${SVC_START_CLASS[$(basename "$jar")]:-}"
    if [ -z "$START_CLASS" ]; then
      echo "[FATAL] start-map.json 缺少 $(basename "$jar") 的 Start-Class" >&2
      exit 1
    fi
    # classpath 含 '*'（Java 通配符），用单引号包裹防止 systemd 在 ExecStart 做 glob 展开；
    # systemd 剥离单引号后把字面 'dir/*' 传给 java，由 JVM 展开通配符。
    EXEC_CMD="$JAVA_HOME_BIN $COMMON_JVM_OPTS $JVM_OPTS -Dspring.profiles.active=prod -Dseata.enabled=false -Daec.instance=$name -cp '$CURRENT/app-classes/$name:$CURRENT/app-libs/$name/*' $START_CLASS"
  else
    EXEC_CMD="$JAVA_HOME_BIN $COMMON_JVM_OPTS $JVM_OPTS -Dspring.profiles.active=prod -Dseata.enabled=false -Daec.instance=$name -jar $CURRENT/$jar"
  fi
  # EnvironmentFile 缺失时用 "-${file}" 让 systemd 忽略（启动会因子系统缺凭据失败，但不会因文件缺失直接报错无法解析 unit）
  assistant_env=""
  if [ "$name" = admin ]; then assistant_env='EnvironmentFile=-/etc/aec/assistant.env'; fi
  cat > "$unit" <<EOF
[Unit]
Description=AEC $name service (prod, JDK17)
After=network-online.target docker.service
Wants=network-online.target

[Service]
Type=simple
User=$RUN_USER
Group=$RUN_USER
WorkingDirectory=$CURRENT/jars
Environment=JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
Environment=SPRING_PROFILES_ACTIVE=prod
Environment=NACOS_SERVER_ADDR=127.0.0.1:8848
Environment=NACOS_NAMESPACE=prod
EnvironmentFile=-$NACOS_ENV
EnvironmentFile=-$AI_ENV
$assistant_env
# seata.enabled=false：源码 @GlobalTransactional 全部注释（业务未用分布式事务），
# 生产无 Seata Server；Seata 2.1.0 默认 fail-fast，TM 连不上 server 会导致所有
# 引入 seata starter 的服务启动即失败（实测复现）。显式关闭该自动配置。
ExecStart=$EXEC_CMD $app
ExecStop=/bin/kill -TERM \$MAINPID
KillMode=mixed
TimeoutStopSec=30
Restart=on-failure
RestartSec=5
StandardOutput=append:$SVC_LOG_DIR/$name.log
StandardError=append:$SVC_LOG_DIR/$name.err.log
# 安全加固（低风险项；ProtectSystem/ProtectHome/ReadWritePaths 因需逐个核实服务实际读写路径，
# 放在功能验收通过后的后续窗口再启用，避免一次全改叠加难以定位的故障面）
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
EOF
  echo "  生成 $unit"
done

# 规范化历史手工 override.conf 里硬编码的 release hash jar 路径。
for odir in /etc/systemd/system/aec-*.service.d; do
  [ -d "$odir" ] || continue
  ov="$odir/override.conf"
  [ -f "$ov" ] || continue
  if grep -qE "$ROOT/releases/[0-9a-f]+/jars" "$ov"; then
    sed -i -E "s#$ROOT/releases/[0-9a-f]+/jars#$CURRENT/jars#g" "$ov"
    echo "[systemd] 已规范化 override: $ov"
  fi
done

systemctl daemon-reload
echo "[systemd] daemon-reload 完成"
# 【2026-12-05 修复】此前仅 echo 出 enable 命令文本并未真正执行，导致 10 服务
# 长期 enabled=disabled（开机不自启）。改为实际执行（幂等，仅建 wants/ 软链，不改运行态）。
echo "[systemd] 启用开机自启:"
# 【长期默认关闭】按 svc-enabled.conf 动态构造启用列表，排除禁用服务。
ENABLE_SVCS=""
for name in gateway admin erp amazon amazon-adv finance data gen quote ai; do
  svc_is_disabled "$name" && continue
  ENABLE_SVCS="$ENABLE_SVCS aec-$name"
done
# 【P1 运维整改 2026-12-12】enable 失败不再静默告警：开机自启未生效属于部署不完整，
# 必须让部署流程显式失败，避免"部署报成功但重启后服务不自启"。
if ! systemctl enable $ENABLE_SVCS 2>&1; then
  echo "[FATAL] systemctl enable 未全部成功：开机自启未生效，部署不完整" >&2
  exit 1
fi
echo "[systemd] 开机自启已启用:${ENABLE_SVCS}"
[ -n "$DISABLED_SVCS" ] && echo "[systemd] 长期禁用（stop+disable，不自启）:${DISABLED_SVCS}"
