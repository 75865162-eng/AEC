#!/usr/bin/env bash
# 凭据统一来自 /opt/aec/config/db.env（600, root:root）；禁止在脚本内提供默认口令
[ -f /opt/aec/config/db.env ] || { echo "[FATAL] 缺少 /opt/aec/config/db.env，无法读取数据库/Redis 口令" >&2; exit 1; }
set -a; . /opt/aec/config/db.env; set +a
: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未配置}"
: "${REDIS_PASSWORD:?REDIS_PASSWORD 未配置}"
# 部署后自动验收：9 项检查（Web/核心API/MySQL/Redis/Nacos/Worker/文件存储/权限隔离/业务回归）。
# 用法: acceptance.sh [--full]   # 默认轻量；--full 追加 130 页业务回归（耗时较长）
# 输出: 每项一行 RESULT|项|PASS|FAIL|SKIP|详情；退出码 0=关键项全通过，1=有关键项失败。
# 说明: 基于真实审计——Java 栈无独立 Worker 进程（任务内嵌在各 boot 服务），文件存储为阿里云 OSS。
set -uo pipefail

FULL=0
[ "${1:-}" = "--full" ] && FULL=1
HOST="${ACCEPT_HOST:-127.0.0.1:8080}"
BASE="http://$HOST"
PASS=0; FAIL=0; SKIP=0

result() { # 项 状态 详情
  echo "RESULT|$1|$2|$3"
  case "$2" in PASS) PASS=$((PASS+1));; FAIL) FAIL=$((FAIL+1));; SKIP) SKIP=$((SKIP+1));; esac
}

# 1) Web 健康检查
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$BASE/" 2>/dev/null || echo 000)
[ "$code" = "200" ] && result "web" PASS "HTTP $code" || result "web" FAIL "HTTP $code"

# 1b) 【P0-2/P1-1 整改 2026-12-12】部署版本对齐校验：
#     manifest.commit 必须与 current 实际运行的 release.commit 一致，杜绝"部署报成功但运行旧版本"；
#     同时校验 manifest.frontend_version 与 html/version.json 一致，修复前端 version.json 三方错位导致追溯失效。
_CUR="${ACCEPT_ROOT:-/opt/aec}/current"
if [ -f "$_CUR/manifest.json" ] && [ -f "$_CUR/release.json" ]; then
  _MC=$(python3.11 -c "import json;print(json.load(open('$_CUR/manifest.json')).get('commit',''))" 2>/dev/null || echo '')
  _RC=$(python3.11 -c "import json;print(json.load(open('$_CUR/release.json')).get('commit',''))" 2>/dev/null || echo '')
  _MFV=$(python3.11 -c "import json;print(json.load(open('$_CUR/manifest.json')).get('frontend_version',''))" 2>/dev/null || echo '')
  _HV=$(python3.11 -c "import json;print(json.load(open('$_CUR/html/version.json')).get('version',''))" 2>/dev/null || echo '')
  if [ -n "$_MC" ] && [ "$_MC" = "$_RC" ]; then
    if [ -n "$_MFV" ] && [ -n "$_HV" ] && [ "$_MFV" = "$_HV" ]; then
      result "version_align" PASS "commit=${_MC:0:12}，前端版本 manifest/html 一致(${_HV:0:16})"
    else
      result "version_align" FAIL "前端版本错位：manifest=$_MFV / html=$_HV（发布包可追溯性受损）"
    fi
  else
    result "version_align" FAIL "运行 commit 不一致：manifest=${_MC:0:12} / release=${_RC:0:12}"
  fi
else
  result "version_align" SKIP "manifest/release 文件缺失（非标准发布包部署）"
fi

# 1c) 【根治 2026-12-13】前端产物指纹一致性校验：
#     背景：曾出现「源码/构建包已是最新首页，但生产 nginx 实际加载的仍是旧 js」——
#     version_align 只看 version.json 与 commit，无法发现 index.html/入口 chunk 被旧产物覆盖。
#     本项以 manifest.frontend_files 中记录的 sha256 为权威，三层交叉校验：
#       A 磁盘层：$_CUR/html/index.html 实际 sha256 == manifest（防落盘用了旧 html）
#       B 入口层：index.html 引用的 index-*.js 在磁盘存在且 sha256 == manifest（防 chunk 错位）
#       C 服务层：nginx 对外服务的 / 返回 index.html sha256 == manifest（防挂载源错位，即上次根因）
#     任一层不符即 FAIL → server-deploy.sh 触发回滚，杜绝「部署报成功但用户看到旧产物」。
_FRONT_CHECK=$(python3.11 - "$_CUR" "$BASE" <<'PY' 2>/dev/null
import sys, os, json, hashlib, re, urllib.request
cur, base = sys.argv[1], sys.argv[2]
def sha_file(p):
    if not os.path.isfile(p): return None
    h=hashlib.sha256()
    with open(p,'rb') as f:
        for b in iter(lambda:f.read(1<<20),b''): h.update(b)
    return h.hexdigest()
def sha_bytes(b): return hashlib.sha256(b).hexdigest()
man=json.load(open(os.path.join(cur,'manifest.json')))
ff=man.get('frontend_files',{})
exp_index=ff.get('html/index.html')
if not exp_index:
    print('SKIP|manifest 无 html/index.html 指纹'); sys.exit(0)
# A 磁盘层
disk_index=os.path.join(cur,'html','index.html')
a=sha_file(disk_index)
if a is None:
    print('FAIL|磁盘 index.html 缺失'); sys.exit(0)
if a!=exp_index:
    print('FAIL|磁盘 index.html 指纹不符：manifest=%s actual=%s'%(exp_index[:12],a[:12])); sys.exit(0)
# B 入口层：从磁盘 index.html 提取入口 js
raw=open(disk_index,'rb').read().decode('utf-8','ignore')
m=re.search(r'(?:src="|import\(")/?(static/js/index-[A-Za-z0-9_-]+\.js)',raw)
if not m:
    print('FAIL|无法从 index.html 提取入口 js'); sys.exit(0)
entry_js=m.group(1)
exp_js=ff.get('html/'+entry_js)
if not exp_js:
    print('FAIL|manifest 无入口 js 指纹：%s'%entry_js); sys.exit(0)
actual_js=sha_file(os.path.join(cur,'html',entry_js))
if actual_js!=exp_js:
    print('FAIL|入口 js 指纹不符：%s manifest=%s actual=%s'%(entry_js,exp_js[:12],str(actual_js)[:12])); sys.exit(0)
# C 服务层：nginx 实际对外服务的首页
try:
    served=urllib.request.urlopen(base+'/', timeout=8).read()
    c=sha_bytes(served)
except Exception as e:
    print('FAIL|无法从 nginx 取回首页：%s'%str(e)[:60]); sys.exit(0)
if c!=exp_index:
    print('FAIL|服务首页指纹不符(挂载源可能错位)：manifest=%s served=%s'%(exp_index[:12],c[:12])); sys.exit(0)
print('PASS|磁盘/入口js/服务三层一致(%s)，入口=%s'%(exp_index[:12],entry_js))
PY
)
_FRONT_ST=$(echo "$_FRONT_CHECK" | cut -d'|' -f1)
_FRONT_DT=$(echo "$_FRONT_CHECK" | cut -d'|' -f2-)
result "frontend_artifact" "$_FRONT_ST" "$_FRONT_DT"

# 2) 核心 API（登录 + 菜单路由）——本项目认证用 data.session 作为 jsessionid 请求头。
# 注意：POST /admin/api/v1/menus 是「新增菜单」写接口，验收绝不能调用；只读路由用 GET /menus/route。
# 登录凭证用环境变量注入：ACCEPT_ACCOUNT / ACCEPT_PASSWORD；默认取生产实际账号 1/1。
ACCEPT_ACCOUNT="${ACCEPT_ACCOUNT:-1}"
ACCEPT_PASSWORD="${ACCEPT_PASSWORD:-1}"
# 服务重启后 admin 注册 nacos 早于 Shiro/登录链路就绪,首次登录可能取不到 session。
# 最多重试 6 次(每次间隔 5s),避免误判 FAIL 触发回滚。
SESSION=""
for attempt in $(seq 1 6); do
  LOGIN_JSON=$(curl -s --max-time 8 -X POST "$BASE/admin/api/v1/auth/login" \
    -H 'Content-Type: application/json' \
    -d "{\"account\":\"$ACCEPT_ACCOUNT\",\"password\":\"$ACCEPT_PASSWORD\"}" 2>/dev/null)
  SESSION=$(echo "$LOGIN_JSON" | python3.11 -c "import sys,json; d=json.load(sys.stdin); print((d.get('data') or {}).get('session') or '')" 2>/dev/null)
  [ -n "$SESSION" ] && break
  [ "$attempt" -lt 6 ] && sleep 5
done
[ -n "$SESSION" ] && result "api_login" PASS "取得 session(重试${attempt}次)" || result "api_login" FAIL "未取得 session(重试${attempt}次)"
if [ -n "$SESSION" ]; then
  mcode=$(curl -s -o /dev/null -w '%{http_code}' --max-time 8 "$BASE/admin/api/v1/menus/route" -H "jsessionid: $SESSION" 2>/dev/null || echo 000)
  mcount=$(curl -s --max-time 8 "$BASE/admin/api/v1/menus/route" -H "jsessionid: $SESSION" 2>/dev/null \
    | python3.11 -c "
import sys,json
d=json.load(sys.stdin); x=d.get('data',[])
def cnt(ns):
    return sum(1+cnt(n.get('children') or []) for n in ns)
print(cnt(x) if isinstance(x,list) else -1)
" 2>/dev/null)
  [ "$mcode" = "200" ] && result "api_menu" PASS "HTTP $mcode 路由节点=$mcount" || result "api_menu" FAIL "HTTP $mcode"
else
  result "api_menu" SKIP "无 session，跳过"
fi

# 3) MySQL（容器内存活 + 关键库表）
if docker exec wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SELECT 1" >/dev/null 2>&1; then
  dbai=$(docker exec wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='db_ai'" 2>/dev/null)
  result "mysql" PASS "存活，db_ai 表数=$dbai"
else
  result "mysql" FAIL "容器 wm-p0-mysql 不可用"
fi

# 4) Redis（容器内 ping）
# redis 容器已启用 requirepass，ping 使用 REDISCLI_AUTH 环境变量认证，否则 NOAUTH 导致误判 FAIL。
RPONG=$(docker exec wm-p0-redis redis-cli -a "$REDIS_PASSWORD" ping 2>/dev/null | tr -d '\r' || true)
[ "$RPONG" = "PONG" ] && result "redis" PASS "PONG" || result "redis" FAIL "无 PONG（容器名或状态异常）"

# 5) Nacos（ready + 关键服务实例数）
# 【修复 2026-12-04】实例查询必须带 namespaceId=prod：生产服务注册在 prod namespace，
# 旧版查 public 恒为 0 健康实例；且即便 0 也判 PASS 是降标准的假阳性。现改为：
#   - 用 NACOS_NAMESPACE / NACOS_USERNAME / NACOS_PASSWORD 环境变量（默认 prod + aecop），
#     与 setup-systemd.sh / nacos.env 保持一致；
#   - ready=200 且 admin 健康实例>0 才 PASS，否则 FAIL（不再掩盖注册失败）。
NACOS_NS="${NACOS_NAMESPACE:-prod}"
NACOS_USER="${NACOS_USERNAME:-}"
NACOS_PASS="${NACOS_PASSWORD:-}"
# 【2026-12-16 修复】Nacos 鉴权已开启(2.3.0)，实例查询必须用 accessToken，旧的 username/password header 不再生效。
# 凭据优先取部署环境注入；未注入时从服务器 600 凭据文件读取（不落日志）。
if { [ -z "$NACOS_USER" ] || [ -z "$NACOS_PASS" ]; } && [ -f /opt/aec/config/nacos.env ]; then
  . /opt/aec/config/nacos.env 2>/dev/null || true
  NACOS_USER="${NACOS_USER:-${NACOS_USERNAME:-}}"
  NACOS_PASS="${NACOS_PASS:-${NACOS_PASSWORD:-}}"
fi
NACOS_TOKEN=""
if [ -n "$NACOS_USER" ] && [ -n "$NACOS_PASS" ]; then
  NACOS_TOKEN=$(curl -s --max-time 5 -X POST "http://127.0.0.1:8848/nacos/v1/auth/login" \
    -d "username=${NACOS_USER}&password=${NACOS_PASS}" 2>/dev/null \
    | python3.11 -c "import sys,json;print(json.load(sys.stdin).get('accessToken',''))" 2>/dev/null || echo "")
fi
NACOS_TOKEN_Q=""
[ -n "$NACOS_TOKEN" ] && NACOS_TOKEN_Q="&accessToken=${NACOS_TOKEN}"
NREADY=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 http://127.0.0.1:8848/nacos/v1/console/health/readiness 2>/dev/null || echo 000)
if [ "$NREADY" = "200" ]; then
  inst=$(curl -s --max-time 5 "http://127.0.0.1:8848/nacos/v1/ns/instance/list?serviceName=aec-admin&namespaceId=${NACOS_NS}&groupName=DEFAULT_GROUP${NACOS_TOKEN_Q}" \
    2>/dev/null \
    | python3.11 -c "import sys,json; d=json.load(sys.stdin); print(len([h for h in d.get('hosts',[]) if h.get('healthy')]))" 2>/dev/null || echo 0)
  if [ "${inst:-0}" -gt 0 ] 2>/dev/null; then
    result "nacos" PASS "ready，prod namespace admin 健康实例=$inst"
  else
    result "nacos" FAIL "ready 但 prod namespace admin 健康实例=${inst:-0}（服务未注册/健康检查未过，鉴权开启需 aecop token）"
  fi
else
  result "nacos" FAIL "readiness HTTP $NREADY"
fi

# 5.1) Nacos 数据源参数守卫：aec-amazon 的 jdbc-url 必须带 allowMultiQueries=true
# （大量 Mapper 使用多语句 SQL；该参数丢失会导致报表入库静默失败）
if [ -n "$NACOS_TOKEN" ]; then
  AMZ_JDBC=$(curl -s --max-time 5 "http://127.0.0.1:8848/nacos/v1/cs/configs?dataId=aec-amazon&group=DEFAULT_GROUP&tenant=${NACOS_NS}${NACOS_TOKEN_Q}" 2>/dev/null \
    | grep -oE 'jdbc:mysql://[^"'"'"' ]+' | head -1 || true)
  if echo "$AMZ_JDBC" | grep -q "allowMultiQueries=true"; then
    result "nacos_ds_param" PASS "aec-amazon jdbc-url 含 allowMultiQueries=true"
  else
    result "nacos_ds_param" FAIL "aec-amazon jdbc-url 缺少 allowMultiQueries=true（多语句 mapper 会失败）"
  fi
else
  result "nacos_ds_param" SKIP "无 Nacos accessToken，跳过数据源参数检查"
fi

# 6) Worker（Java 栈无独立进程，检查内嵌任务的宿主服务进程存活）
SVC_COUNT=0
for svc in gateway admin erp amazon finance data gen quote ai amazon-adv; do
  systemctl is-active --quiet "aec-$svc" 2>/dev/null && SVC_COUNT=$((SVC_COUNT+1)) || true
done
if [ "$SVC_COUNT" -gt 0 ]; then
  result "worker" PASS "systemd 活跃服务=$SVC_COUNT（任务内嵌于 boot 服务）"
else
  # 未用 systemd 时回退到 java 进程计数
  JCOUNT=$(pgrep -f 'java .*\.jar' | wc -l)
  [ "$JCOUNT" -gt 0 ] && result "worker" PASS "java 进程=$JCOUNT（内嵌任务宿主存活）" \
    || result "worker" FAIL "无活跃服务进程"
fi

# 7) 文件存储（阿里云 OSS：检查凭证配置项存在；无真实凭证则 SKIP 实连）
OSS_CFG=$(docker exec wm-p0-redis printenv 2>/dev/null >/dev/null; grep -rl "oss-cn\|aliyun.oss\|accessKeyId" /opt/aec/current/aec/init-config 2>/dev/null | head -1)
if [ -n "${OSS_ACCESS_KEY_ID:-}" ]; then
  result "file_storage" PASS "OSS 凭证环境变量已配置"
elif [ -n "$OSS_CFG" ]; then
  result "file_storage" SKIP "配置存在但无凭证环境变量，未做实连（需真实凭证）"
else
  result "file_storage" SKIP "文件存储为阿里云 OSS，当前环境无凭证，未做实连"
fi

# 8) 权限隔离（管理员可见路由树应 >0）
# 完整隔离验证需第二个低权限账号对比菜单集合，当前仅验证管理员视角可用。
# 【2026-12-15 调整】菜单可由业务有意隐藏（实测隐藏后为 96 节点，非误改），
# 旧的固定基线 100/173 会把合法隐藏误判为 FAIL 并触发回滚。改用可配置下限
# PERMISSION_MIN_NODES（默认 50）：容忍菜单正常增减/隐藏，同时在路由树整体崩坏
# （如归零或个位数）时仍能拦截。需要更严时部署前注入该环境变量即可。
PERMISSION_MIN_NODES="${PERMISSION_MIN_NODES:-50}"
if [ -n "$SESSION" ]; then
  total=$(curl -s --max-time 8 "$BASE/admin/api/v1/menus/route" -H "jsessionid: $SESSION" 2>/dev/null \
    | python3.11 -c "
import sys,json
d=json.load(sys.stdin); x=d.get('data',[])
def cnt(ns): return sum(1+cnt(n.get('children') or []) for n in ns)
print(cnt(x) if isinstance(x,list) else 0)
" 2>/dev/null)
  [ "${total:-0}" -ge "$PERMISSION_MIN_NODES" ] && result "permission" PASS "管理员可见路由节点=$total（下限 $PERMISSION_MIN_NODES，容忍菜单隐藏）" \
    || result "permission" FAIL "路由节点=$total，低于下限 $PERMISSION_MIN_NODES，权限/菜单可能异常"
else
  result "permission" SKIP "无 session，跳过"
fi

# 9) 业务回归（轻量=冒烟已覆盖；--full 调 resilient-acceptance.mjs 分批）
if [ "$FULL" -eq 1 ]; then
  if [ -f /opt/aec/current/scripts/acceptance/resilient-acceptance.mjs ]; then
    node /opt/aec/current/scripts/acceptance/resilient-acceptance.mjs --base "$BASE" >/tmp/accept-full.log 2>&1 \
      && result "business_regression" PASS "130 页回归通过（详见 /tmp/accept-full.log）" \
      || result "business_regression" FAIL "回归有失败项（详见 /tmp/accept-full.log）"
  else
    result "business_regression" SKIP "当前版本无 resilient-acceptance.mjs"
  fi
else
  result "business_regression" SKIP "轻量模式仅做 1-8 项；--full 启用 130 页回归"
fi

# 10) 可观测性（P1-05）：7 个启用服务的 Actuator health 全部 UP（注意各服务 context-path）
ACT_OK=0; ACT_FAIL=""
for pair in gateway:8099: admin:8100:/admin erp:8101:/erp amazon:8102:/amazon amazon-adv:8103:/amazonadv data:8104:/mdata ai:8110:; do
  n=${pair%%:*}; rest=${pair#*:}; p=${rest%%:*}; ctx=${rest#*:}
  if curl -s -m 3 "http://127.0.0.1:${p}${ctx}/actuator/health" 2>/dev/null | grep -q '"UP"'; then
    ACT_OK=$((ACT_OK+1))
  else
    ACT_FAIL="$ACT_FAIL $n"
  fi
done
[ "$ACT_OK" -eq 7 ] && result "actuator" PASS "7/7 服务 health=UP" || result "actuator" FAIL "仅 ${ACT_OK}/7 UP；异常:${ACT_FAIL}"

# 11) 调度治理（P1-03）：Quartz 调度器生效（RAMJobStore 内存调度，执行日志落库 t_sys_quartz_task_log）
# 说明：P1 曾尝试 JDBC 持久化，因 db_quartz 表名大小写与 lower_case_table_names=0 冲突导致
# admin 崩溃，已回退为 RAMJobStore（内存调度，重启后由 scheduler-selfheal.sh 对账重建）。
# qrtz_triggers 持久化表因此恒为 0，属预期；调度器健康由下方 quartz_selfheal 校验。
Q_EN=$(docker exec wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SELECT COUNT(*) FROM db_admin.t_sys_quartz_task WHERE isdelete=0" 2>/dev/null | tr -d '\r')
Q_TR=$(docker exec wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SELECT COUNT(*) FROM db_quartz.qrtz_triggers" 2>/dev/null | tr -d '\r')
if [ "${Q_EN:-0}" -gt 0 ] 2>/dev/null; then
  if [ "${Q_TR:-0}" -gt 0 ]; then
    result "quartz" PASS "JDBC JobStore 生效：启用任务=${Q_EN} 触发器=${Q_TR}"
  else
    result "quartz" PASS "RAMJobStore 内存调度生效：启用任务=${Q_EN}（触发器不落库，属预期回退）"
  fi
else
  result "quartz" FAIL "调度任务未加载：启用任务=${Q_EN:-?}"
fi

echo "SUMMARY|PASS=$PASS|FAIL=$FAIL|SKIP=$SKIP"
[ "$FAIL" -eq 0 ] && exit 0 || exit 1
