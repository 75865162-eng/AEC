#!/usr/bin/env bash
# 生产端部署脚本（由 CI 上传 bundle 后远程调用）
# 用法: server-deploy.sh <bundle临时目录> <发布根目录>
#   server-deploy.sh /tmp/aec-release-<sha> /opt/aec
# 流程: 互斥 -> SHA256校验 -> 版本目录 -> DB迁移(备份) -> 原子切换 -> 优雅重启 -> 9项验收 -> 失败回滚 -> 报告
# 红线: DB迁移失败不自动回滚数据库；不清空 Redis；不覆盖配置；不删业务数据。
set -uo pipefail

BUNDLE="${1:?缺少 bundle 目录}"
ROOT="${2:-/opt/aec}"
# 【长期默认关闭开关】从本次发布包内 svc-enabled.conf 读取禁用服务清单（随包发放、版本配套）；
# 缺失时视为空（全部启用，保持旧行为）。
if [ -f "$BUNDLE/deploy/aec-p0/svc-enabled.conf" ]; then . "$BUNDLE/deploy/aec-p0/svc-enabled.conf"; else DISABLED_SVCS=""; svc_is_disabled(){ return 1; }; fi
LOCK="$ROOT/.deploy.lock"
RELEASES="$ROOT/releases"
CURRENT="$ROOT/current"
LOG_DIR="$ROOT/logs"
# Nacos 健康检查参数（回滚段也会用，故在脚本早处统一初始化，避免 set -u 下未定义）。
# 【2026-12-16 修复】Nacos 鉴权已开启(2.3.0)，实例查询必须用 accessToken，旧的 username/password header 不再生效。
NACOS_NS="${NACOS_NAMESPACE:-prod}"
NACOS_USER="${NACOS_USERNAME:-}"
NACOS_PASS="${NACOS_PASSWORD:-}"
# 凭据优先取部署环境注入；未注入时从服务器 600 凭据文件读取（不落日志）。
if { [ -z "$NACOS_USER" ] || [ -z "$NACOS_PASS" ]; } && [ -f /opt/aec/config/nacos.env ]; then
  . /opt/aec/config/nacos.env 2>/dev/null || true
  NACOS_USER="${NACOS_USER:-${NACOS_USERNAME:-}}"
  NACOS_PASS="${NACOS_PASS:-${NACOS_PASSWORD:-}}"
fi
# 登录取 accessToken（Nacos 2.x 鉴权实例查询必需）；返回拼好的 URL 查询串（含 & 前缀或空）。
nacos_token_q() {
  local tok=""
  if [ -n "$NACOS_USER" ] && [ -n "$NACOS_PASS" ]; then
    tok=$(curl -s --max-time 5 -X POST "http://127.0.0.1:8848/nacos/v1/auth/login" \
      -d "username=${NACOS_USER}&password=${NACOS_PASS}" 2>/dev/null \
      | python3.11 -c "import sys,json;print(json.load(sys.stdin).get('accessToken',''))" 2>/dev/null || echo "")
  fi
  [ -n "$tok" ] && printf '&accessToken=%s' "$tok"
}
NACOS_TOKEN_Q="$(nacos_token_q)"
# 前端：nginx 的 bind-mount 源是一个固定软链，指向当前版本的 html 目录。
# 切换 current 后重启 nginx 使其重新解析新 inode（历史 html swap 旧 inode 500 的根因）。
# 默认值跟随 ROOT（生产 ROOT=/opt/aec → /opt/aec/html），不再硬编码旧项目路径 /home/ubuntu/tt。
# CI 走版本目录挂载、不依赖此软链；手动执行时用该默认值可避免误建旧路径目录。
HTML_LINK="${HTML_LINK:-$ROOT/html}"
NGINX_CONTAINER="${NGINX_CONTAINER:-wm-p0-nginx}"
KEEP_RELEASES="${KEEP_RELEASES:-3}"
# 部署后清理策略：pre-deploy 快照保留数 + 历史遗留文件所在家目录。
# pre-deploy 快照由 deploy-release.sh 每次切换前生成，历史只建不删 → 此处统一回收。
KEEP_PREDEPLOY="${KEEP_PREDEPLOY:-2}"
CLEAN_HOME="${CLEAN_HOME:-/home/ubuntu}"
# nginx 容器 bind-mount 的是「版本目录内」的 deploy/aec-p0/{html,certs}，
# 而非 HTML_LINK。版本化后这两个源在新版本里可能为空/缺证书，restart 会导致
# nginx 起不来(缺证书)或 403(空 html)。此处维护一个不受版本清理影响的证书稳定副本。
CERTS_LIVE="$ROOT/certs-live"
mkdir -p "$RELEASES" "$LOG_DIR"

log() { echo "[$(date '+%H:%M:%S')] $*"; }

# privkey.pem 常以 root:root 600 落地（certbot/setup-https），ubuntu 普通用户无法读取。
# 证书复制统一走此函数：先试普通 cp，失败则 sudo -n 提权复制（本机 sudo 免密已配置）。
cp_cert() {
  cp -a "$@" 2>/dev/null || sudo -n cp -a "$@" 2>/dev/null
}

# 【2026-12-04 根治】nginx 容器 bind-mount 源自愈（三个源全覆盖）。
# 背景：nginx 容器在首次创建时把 3 个宿主机路径写死为 bind-mount 源
#   (ab7eb9aa8d6c/deploy/aec-p0/{nginx.conf,html,certs})，不随 current 切换。
# 版本被 KEEP_RELEASES 清理后，旧加固逻辑只修复 html 软链，却用 mkdir -p 重建了
# 空壳目录，使 nginx.conf 源变成「空目录」；docker restart 时把目录挂到文件
# (default.conf) 报 "not a directory" → 容器 Exited(127) → web=0 → 误触发回滚。
# 本函数在每次 docker restart nginx 前调用，探测容器实际挂载的 3 个源并逐一修复：
#   - html:        软链/缺失 → 指向 $1(html目录)
#   - nginx.conf:  必须是文件；空目录/缺失则从 $2 复制真实配置覆盖
#   - certs:       目录，确保 fullchain.pem/privkey.pem 存在（从 certs-live 补）
# 用法: ensure_nginx_mounts <html目录> <nginx.conf源文件>
ensure_nginx_mounts() {
  local html_dir="$1" conf_src="${2:-}"
  command -v docker >/dev/null 2>&1 || return 0
  docker ps --format '{{.Names}}' 2>/dev/null | grep -qx "$NGINX_CONTAINER" || return 0

  local src_html src_conf src_certs
  src_html=$(docker inspect "$NGINX_CONTAINER" \
    --format '{{range .Mounts}}{{if eq .Destination "/usr/share/nginx/html"}}{{.Source}}{{end}}{{end}}' 2>/dev/null)
  src_conf=$(docker inspect "$NGINX_CONTAINER" \
    --format '{{range .Mounts}}{{if eq .Destination "/etc/nginx/conf.d/default.conf"}}{{.Source}}{{end}}{{end}}' 2>/dev/null)
  src_certs=$(docker inspect "$NGINX_CONTAINER" \
    --format '{{range .Mounts}}{{if eq .Destination "/etc/letsencrypt/certs"}}{{.Source}}{{end}}{{end}}' 2>/dev/null)

  # 1) html 源：只要未指向目标 html_dir 就重定向（软链/实体陈旧目录/缺失全覆盖）。
  # 【2026-12-05 根治】此前条件仅 [ -L ] || [ ! -e ]，遗漏"实体目录且内容陈旧"的情况：
  # nginx 容器 bind-mount 源固定在首次创建时的版本实体目录（如 ab7eb9aa8d6c/.../html），
  # 部署切换 current 后该源仍指向旧版本，前端 hash 与新 jar/版本不匹配 → 页面加载到旧资源。
  # 实测本次部署后端已切 c10605ec 但前端仍停在 ab7eb9aa8d6c（index hash 不一致）。
  # 修复：实体目录先备份重命名为 .pre-switch-<ts>（保留可回滚），再建软链指向新版本 html。
  if [ -n "$src_html" ] && [ -d "$html_dir" ]; then
    if [ "$(readlink -f "$src_html" 2>/dev/null || true)" != "$html_dir" ]; then
      mkdir -p "$(dirname "$src_html")" 2>/dev/null || true
      if [ -d "$src_html" ] && [ ! -L "$src_html" ]; then
        sudo -n mv -T "$src_html" "${src_html}.pre-switch-$(date +%Y%m%d-%H%M%S)" 2>/dev/null \
          || mv -T "$src_html" "${src_html}.pre-switch-$(date +%Y%m%d-%H%M%S)" 2>/dev/null || true
      fi
      sudo -n ln -sfn "$html_dir" "$src_html" 2>/dev/null || ln -sfn "$html_dir" "$src_html" 2>/dev/null || true
      log "[nginx自愈] html 挂载源已重定向：$src_html -> $html_dir" >&2
    fi
  fi

  # 2) nginx.conf 源：必须是「文件」，且内容需随版本同步。
  # 【2026-12-18 修复】此前仅在源缺失/非文件时重建，bind-mount 源固定在首次创建版本目录，
  # 导致后续版本对 nginx.conf 的任何修改（如 proxy_hide_header）永远不会生效；改为每次比对内容并覆盖。
  if [ -n "$src_conf" ]; then
    mkdir -p "$(dirname "$src_conf")" 2>/dev/null || true
    if [ ! -f "$src_conf" ]; then
      sudo -n rm -rf "$src_conf" 2>/dev/null || rm -rf "$src_conf" 2>/dev/null || true
    fi
    [ -z "$conf_src" ] && conf_src="/opt/aec/current/deploy/aec-p0/nginx.conf"
    if [ -f "$conf_src" ] && { [ ! -f "$src_conf" ] || ! cmp -s "$conf_src" "$src_conf" 2>/dev/null; }; then
      sudo -n cp -a "$conf_src" "$src_conf" 2>/dev/null || cp -a "$conf_src" "$src_conf" 2>/dev/null || true
      log "[nginx自愈] nginx.conf 挂载源已同步：$src_conf <- $conf_src" >&2
    elif [ ! -f "$conf_src" ]; then
      log "[nginx自愈] 警告：找不到 nginx.conf 源 $conf_src" >&2
    fi
  fi

  # 3) certs 源：确保证书文件存在（bind-mount 源是目录，缺文件则 nginx 443 起不来）
  if [ -n "$src_certs" ] && [ -d "$CERTS_LIVE" ]; then
    mkdir -p "$src_certs" 2>/dev/null || sudo -n mkdir -p "$src_certs" 2>/dev/null || true
    for f in fullchain.pem privkey.pem; do
      if [ ! -f "$src_certs/$f" ] && [ -f "$CERTS_LIVE/$f" ]; then
        sudo -n cp -a "$CERTS_LIVE/$f" "$src_certs/$f" 2>/dev/null || cp -a "$CERTS_LIVE/$f" "$src_certs/$f" 2>/dev/null || true
        log "[nginx自愈] 证书已补齐：$src_certs/$f" >&2
      fi
    done
  fi
}

# ---- 耗时采集与报告 ----
T0=$(date +%s)
declare -A STAGE_T
STAGE_T[x]=$T0
stage_done() { STAGE_T[$1]=$(date +%s); }
REPORT="$LOG_DIR/deployment-report-$(date +%Y%m%d-%H%M%S).json"
REPORT_RESULT="failed"; ROLLBACK="false"; FAIL_REASON=""
ACCEPT_LINES=""
declare -A ACCEPT_COUNTS
ACCEPT_COUNTS[PASS]=0; ACCEPT_COUNTS[FAIL]=0; ACCEPT_COUNTS[SKIP]=0
write_report() {
  python3.11 - "$REPORT" "$SHA" "${SOURCE_BRANCH:-unknown}" "$REPORT_RESULT" "$ROLLBACK" \
    "$FAIL_REASON" "$CHANGE_TIER" "$CHANGE_TYPES" \
    "${STAGE_T[lock]:-$T0}" "${STAGE_T[verify]:-$T0}" "${STAGE_T[stage]:-$T0}" \
    "${STAGE_T[migrate]:-$T0}" "${STAGE_T[switch]:-$T0}" "${STAGE_T[start]:-$T0}" \
    "${STAGE_T[health]:-$T0}" "${STAGE_T[accept]:-$T0}" "$T0" \
    "${ACCEPT_COUNTS[PASS]}" "${ACCEPT_COUNTS[FAIL]}" "${ACCEPT_COUNTS[SKIP]}" \
    "${TOTAL_FILES:-0}" "${CHANGED_FILES:-0}" "${REUSED_FILES:-0}" <<'PY'
import sys, json, datetime
r=sys.argv
def dur(a,b): return max(0, int(b)-int(a))
data={
  "commit": r[2], "branch": r[3], "result": r[4], "rolled_back": r[5]=='true',
  "fail_reason": r[6], "change_tier": r[7], "change_types": r[8],
  "total_seconds": dur(r[9], r[17]),
  "stages_seconds": {
    "lock": dur(r[9],r[10]), "verify": dur(r[10],r[11]), "stage": dur(r[11],r[12]),
    "migrate": dur(r[12],r[13]), "switch": dur(r[13],r[14]), "start": dur(r[14],r[15]),
    "health": dur(r[15],r[16]), "accept": dur(r[16],r[17]),
  },
  "acceptance": {"pass": int(r[18]), "fail": int(r[19]), "skip": int(r[20])},
  "delta": {"total_files": int(r[21]), "written_files": int(r[22]), "reused_files": int(r[23])},
  "generated_at": datetime.datetime.now().isoformat(timespec='seconds'),
}
open(r[1],'w').write(json.dumps(data,ensure_ascii=False,indent=2)+"\n")
print(json.dumps(data,ensure_ascii=False))
PY
}
finish() { write_report > "$LOG_DIR/report-last.json" 2>/dev/null || true; }
trap finish EXIT

# 1) 部署互斥
exec 9>"$LOCK"
if ! flock -n 9; then
  log "已有部署进行中，本次放弃（互斥）" >&2
  FAIL_REASON="部署互斥锁被占用"; exit 1
fi
stage_done lock

# 2) SHA256 校验
log "[verify] 校验产物完整性"
( cd "$BUNDLE" && sha256sum -c SHA256SUMS >/dev/null ) || { FAIL_REASON="SHA256 校验失败"; log "$FAIL_REASON" >&2; exit 1; }
SHA=$(python3.11 -c "import json;print(json.load(open('$BUNDLE/release.json'))['commit'][:12])" 2>/dev/null || echo "unknown")
CHANGE_TIER=$(python3.11 -c "import json;print(json.load(open('$BUNDLE/release.json')).get('change_tier','unknown'))" 2>/dev/null || echo unknown)
CHANGE_TYPES=$(python3.11 -c "import json;print(json.load(open('$BUNDLE/release.json')).get('change_types','unknown'))" 2>/dev/null || echo unknown)
SOURCE_BRANCH=$(python3.11 -c "import json;print(json.load(open('$BUNDLE/release.json')).get('branch','unknown'))" 2>/dev/null || echo unknown)
# 增量重启范围：仅 svc 档且 services 非空时按列表重启；ui 档不动后端；其余(full/未知)全量。
# 【长期默认关闭】基础清单按 svc-enabled.conf 剔除禁用服务，确保任何档位都不拉起它们。
ALL_SVCS_BASE="gateway admin erp amazon amazon-adv finance data gen quote ai"
ALL_SVCS=""
for s in $ALL_SVCS_BASE; do svc_is_disabled "$s" || ALL_SVCS="$ALL_SVCS $s"; done
ALL_SVCS="${ALL_SVCS# }"
CHANGE_SVCS=$(python3.11 -c "import json;print(','.join(json.load(open('$BUNDLE/release.json')).get('services',[]) or []))" 2>/dev/null || echo "")
# svc 档显式指定的服务也可能含禁用项，同样过滤，逗号分隔。
if [ -n "$CHANGE_SVCS" ]; then
  FILTERED=""
  IFS=',' read -ra _CSV <<< "$CHANGE_SVCS"
  for s in "${_CSV[@]}"; do [ -z "$s" ] && continue; svc_is_disabled "$s" || FILTERED="$FILTERED,$s"; done
  CHANGE_SVCS="${FILTERED#,}"
fi
if [ "$CHANGE_TIER" = "svc" ] && [ -n "$CHANGE_SVCS" ]; then
  RESTART_SVCS="${CHANGE_SVCS//,/ }"
elif [ "$CHANGE_TIER" = "ui" ]; then
  RESTART_SVCS=""
else
  RESTART_SVCS="$ALL_SVCS"
fi
# 新密钥在 admin 下次启动时才生效；即使发布仅改 UI，也纳入滚动重启。
if [ -f /etc/aec/assistant-restart-pending ] && ! svc_is_disabled admin; then
  case " $RESTART_SVCS " in *' admin '*) ;; *) RESTART_SVCS="${RESTART_SVCS:+$RESTART_SVCS }admin" ;; esac
fi
log "[scope] 档位=$CHANGE_TIER 受影响服务=${CHANGE_SVCS:-无} 本次重启=${RESTART_SVCS:-无(仅前端)}"
[ -n "${DISABLED_SVCS:-}" ] && log "[scope] 长期禁用（不拉起、主动停）: $DISABLED_SVCS"
NEW="$RELEASES/$SHA"
log "[stage] 版本 $SHA 档位 $CHANGE_TIER 类型 $CHANGE_TYPES"
stage_done verify

# 3) 新版本独立目录（不覆盖旧版本）—— 按文件增量落盘
# 目标：只把「内容变化的文件」写到新版本目录，未变文件与旧版本共享 inode（零字节复制）。
# 做法：
#   1) 旧版本目录 cp -al 硬链接继承到 $NEW（只建目录项，不复制字节，瞬时完成）；
#   2) rsync -aH --checksum 用本次 bundle 覆盖 $NEW：按内容比对，仅变化文件写新内容
#      （自动断开与旧版本的硬链接，copy-on-write，绝不污染旧版本）；--delete 删除 bundle 中已不存在的文件
#      （前端 Vite hash 文件名更新时，旧 hash 资源必须删除）。
#      -H/--hard-links：保留 bundle 内部 app-libs/.pool/<sha>.jar 与各服务 lib 目录之间的硬链接
#      （瘦 jar 去重方案，实测 cp -al 继承 + rsync -aH --delete 组合下硬链接关系保留且不污染旧版本；
#       不加 -H 会导致落盘后硬链接断开、磁盘占用回涨到 1.3G）。
# 语义与原来的 `cp -a bundle/. $NEW/` 完全等价（已本地逐文件 diff 验证），
# 但未变更文件不再逐字节复制，落盘成本从 O(全量) 降为 O(差异)。
# 版本目录 + current 软链 + 回滚链保持不变，安全性不降级。
log "[stage] 写入 $NEW（增量落盘）"
OLD_TARGET=""
[ -e "$CURRENT" ] && OLD_TARGET="$(readlink -f "$CURRENT" || true)"
rm -rf "$NEW"; mkdir -p "$NEW"
if [ -n "$OLD_TARGET" ] && [ -d "$OLD_TARGET" ] && command -v rsync >/dev/null 2>&1; then
  cp -al "$OLD_TARGET"/. "$NEW"/ 2>/dev/null || true
  rsync -aH --checksum --delete "$BUNDLE"/ "$NEW"/ \
    || { FAIL_REASON="增量落盘失败（rsync 差异覆盖）"; log "$FAIL_REASON" >&2; exit 1; }
  # 统计增量效果： bundle 内文件总数 / 相对旧版本真正写入的文件数。
  TOTAL_FILES=$(cd "$BUNDLE" && find . -type f ! -name '.*' | wc -l)
  CHANGED_FILES=$(cd "$BUNDLE" && find . -type f ! -name '.*' -print0 \
    | while IFS= read -r -d '' f; do
        cmp -s "$BUNDLE/$f" "$OLD_TARGET/$f" 2>/dev/null || printf x
      done | wc -c)
  REUSED_FILES=$((TOTAL_FILES - CHANGED_FILES))
  log "[stage] 增量统计：本次产物 $TOTAL_FILES 个文件，写入(新增/修改) $CHANGED_FILES，复用(未变) $REUSED_FILES"
else
  # 兜底：无旧版本 / 无 rsync 时，退回原来的全量复制（行为不变，保证可用）。
  log "[stage] 无增量基线或 rsync 不可用，回退全量 cp -a"
  cp -a "$BUNDLE"/. "$NEW"/ \
    || { FAIL_REASON="全量落盘失败（cp -a）"; log "$FAIL_REASON" >&2; exit 1; }
  TOTAL_FILES=$(cd "$BUNDLE" && find . -type f ! -name '.*' | wc -l)
  CHANGED_FILES="$TOTAL_FILES"; REUSED_FILES=0
fi
stage_done stage

# 4) DB 迁移（幂等；失败停止，不回滚数据库）
log "[migrate] 数据库迁移（幂等）"
if [ -f "$NEW/deploy/aec-p0/migrate.sh" ]; then
  bash "$NEW/deploy/aec-p0/migrate.sh" wm-p0-mysql db_admin "$NEW/deploy/aec-p0/mysql-init" \
    || { FAIL_REASON="db_admin 迁移失败，转人工（不回滚数据库）"; log "$FAIL_REASON" >&2; exit 1; }
  bash "$NEW/deploy/aec-p0/migrate.sh" wm-p0-mysql db_ai "$NEW/deploy/aec-p0/mysql-init" \
    || { FAIL_REASON="db_ai 迁移失败，转人工（不回滚数据库）"; log "$FAIL_REASON" >&2; exit 1; }
fi
stage_done migrate

# 5) 原子切换（后端 current + 前端 html 软链同一版本）
# 【回滚完整性 2026-12-04】切换前备份当前 10 个 systemd unit 到版本外稳定目录。
# 旧版回滚必须同时恢复旧版 unit（JVM 参数/profile/seata开关/运行用户/EnvironmentFile），
# 否则会出现「旧 jar + 新 unit」错配（实测根因：回滚只切 current 不还原 unit）。
UNIT_BAK="$ROOT/.rollback-units"
rm -rf "$UNIT_BAK" && mkdir -p "$UNIT_BAK"
for svc in gateway admin erp amazon amazon-adv finance data gen quote ai; do
  [ -f "/etc/systemd/system/aec-$svc.service" ] && cp -a "/etc/systemd/system/aec-$svc.service" "$UNIT_BAK/aec-$svc.service"
done
log "[switch] 已备份切换前 systemd unit 到 $UNIT_BAK（$(ls "$UNIT_BAK" 2>/dev/null | wc -l) 个）"
log "[switch] 原子切换到新版本"
ln -sfn "$NEW" "$CURRENT.tmp" && mv -Tf "$CURRENT.tmp" "$CURRENT"
# nginx 挂载源就绪（版本化遗留缺陷修复，幂等）：
# 1) 证书：优先用稳定副本 CERTS_LIVE；首次从其历史路径迁移并缓存，避免每版本打包证书。
if [ -d "$NEW/deploy/aec-p0" ]; then
  mkdir -p "$CERTS_LIVE"
  # 证书源候选：setup-https.sh 的落地目录 $ROOT/certs 是权威来源；
  # 再兼容历史路径、HTML_LINK 同级 certs，以及当前运行版本目录内的 certs（回滚场景）。
  # 注意：$CURRENT 此刻已切换到 $NEW，取旧版本证书必须用切换前保存的 $OLD_TARGET（第100行）。
  OLD_TARGET_CERTS="$OLD_TARGET/deploy/aec-p0/certs"
  # Let's Encrypt certbot 权威落地目录 /etc/letsencrypt/live/<domain>/ 是证书的真正来源。
  # 历史 bug：候选路径只有版本目录/ROOT/certs/容器，从未包含此权威源，导致全新环境
  # 永远找不到证书 → nginx 因 ssl_certificate 缺失整体启动失败 → web=0 回滚。
  # 动态扫描 live/ 下所有域名(如 aecob.com / esmorah.com)，命中即缓存到 CERTS_LIVE。
  LE_LIVE_CERTS=""
  if [ -d /etc/letsencrypt/live ]; then
    LE_LIVE_CERTS=$(find /etc/letsencrypt/live -mindepth 2 -maxdepth 2 -name fullchain.pem 2>/dev/null \
      | head -1 | xargs -r dirname)
    [ -n "$LE_LIVE_CERTS" ] && log "[switch] 发现 Let's Encrypt 证书目录：$LE_LIVE_CERTS" >&2
  fi
  for f in fullchain.pem privkey.pem; do
    if [ ! -f "$CERTS_LIVE/$f" ]; then
      for src in "$OLD_TARGET_CERTS/$f" "$ROOT/certs/$f" \
                 "/home/ubuntu/tt/deploy/aec-p0/certs/$f" "$(dirname "$HTML_LINK")/certs/$f" \
                 "$LE_LIVE_CERTS/$f"; do
        [ -n "$src" ] && [ -f "$src" ] && cp_cert "$src" "$CERTS_LIVE/$f" && break
      done
    fi
    # 终极兜底：从正在运行的 nginx 容器导出（容器当前挂载的证书一定是生效中的）。
    # 版本化后宿主机证书路径几经变迁，容器内的副本是唯一可靠来源。
    if [ ! -f "$CERTS_LIVE/$f" ] && command -v docker >/dev/null 2>&1 \
       && docker ps --format '{{.Names}}' 2>/dev/null | grep -qx "$NGINX_CONTAINER"; then
      docker cp "$NGINX_CONTAINER:/etc/letsencrypt/certs/$f" "$CERTS_LIVE/$f" >/dev/null 2>&1 || true
      [ -f "$CERTS_LIVE/$f" ] && log "[switch] 证书从运行中的 nginx 容器导出：$f" >&2
    fi
  done
  NGINX_CERTS="$NEW/deploy/aec-p0/certs"
  if [ -f "$CERTS_LIVE/fullchain.pem" ] && [ -f "$CERTS_LIVE/privkey.pem" ]; then
    mkdir -p "$NGINX_CERTS"
    cp_cert "$CERTS_LIVE"/fullchain.pem "$CERTS_LIVE"/privkey.pem "$NGINX_CERTS"/ \
      || log "[switch] 警告：证书复制到版本目录失败（nginx 可能因缺证书启动失败）" >&2
  else
    # 证书缺失会导致 nginx 因 ssl_certificate 文件不存在整体启动失败（连 80 也起不来 → web=0 回滚）。
    # 先尽力从旧版本目录再取一次（回滚链路上 OLD_TARGET 可能有证书）。
    for f in fullchain.pem privkey.pem; do
      if [ ! -f "$CERTS_LIVE/$f" ] && [ -n "$OLD_TARGET_CERTS" ] && [ -f "$OLD_TARGET_CERTS/$f" ]; then
        cp_cert "$OLD_TARGET_CERTS/$f" "$CERTS_LIVE/$f" || true
      fi
    done
    if [ -f "$CERTS_LIVE/fullchain.pem" ] && [ -f "$CERTS_LIVE/privkey.pem" ]; then
      mkdir -p "$NGINX_CERTS" && cp_cert "$CERTS_LIVE"/fullchain.pem "$CERTS_LIVE"/privkey.pem "$NGINX_CERTS"/ || true
      log "[switch] 证书已从当前运行版本目录补齐到新版本" >&2
    else
      # 【2026-12-02 事故修复】不再静默删除 443 块。
      # 旧逻辑在所有证书候选都失败时，用 sed 删掉整个 443 server 块，让 nginx 只启 80，
      # 于是 web=200 验收通过、部署"成功"，但 aecob.com 的 HTTPS 已全部 502
      # （实测生产 HTTPS 由源站 443 直接承载，CF Pingora 回源到此）。80 健康检查发现不了。
      # 上面已有多级兜底（OLD_TARGET / LE权威路径 / docker cp 运行中容器 / 旧版本目录），
      # 走到这里说明证书确实缺失，应让问题暴露：保留 443 配置，nginx 因 ssl_certificate
      # 缺失启动失败 → 验收 FAIL → 回滚 → 人工介入，而不是悄悄降级成一个"半瘫"的站点。
      MISSING=""
      [ -f "$CERTS_LIVE/fullchain.pem" ] || MISSING="$MISSING fullchain.pem"
      [ -f "$CERTS_LIVE/privkey.pem" ] || MISSING="$MISSING privkey.pem"
      FAIL_REASON="SSL 证书耗尽所有候选仍缺失（缺:$MISSING），保留443配置，需人工补齐"
      log "[switch] 严重警告：$FAIL_REASON" >&2
    fi
  fi
  # 2) html：start-all.sh 用 $NEW/deploy/aec-p0 作为 compose 目录，nginx 挂载 ./html
  # 即 $NGINX_HTML；而前端产物实际在 $NEW/html。必须让 $NGINX_HTML 指向 $NEW/html，
  # 否则 nginx 挂载空目录 → web=0 验收失败回滚。原逻辑只在"空目录"时软链，若该路径
  # 是占位目录/非空/不存在则遗漏，导致新版本前端挂载源错误。这里统一处理。
  NGINX_HTML="$NEW/deploy/aec-p0/html"
  if [ -d "$NEW/html" ] && [ ! -L "$NGINX_HTML" ]; then
    if [ -d "$NGINX_HTML" ]; then
      # 非空占位目录先备份再移除，避免误删；空目录直接移除。
      if [ -n "$(ls -A "$NGINX_HTML" 2>/dev/null)" ]; then
        mv -Tf "$NGINX_HTML" "${NGINX_HTML}.pre-ci" 2>/dev/null || true
      else
        rmdir "$NGINX_HTML" 2>/dev/null || true
      fi
    fi
    if [ ! -e "$NGINX_HTML" ]; then
      ln -sfn "$NEW/html" "$NGINX_HTML" \
        && log "[switch] nginx html 挂载源已软链到 $NEW/html"
    fi
  fi
fi
# 前端：把 nginx 挂载源软链指向新版本的 html 目录。
# 幂等：首次迁移时 HTML_LINK 可能是物理目录，需先移除（其内容已在版本目录/备份中）。
if [ -d "$NEW/html" ]; then
  # 【2026-12-04 加固】HTML_LINK 父目录可能不存在，不先建目录则下方 ln 报
  # "No such file or directory" 静默失败，前端挂载源不更新。
  mkdir -p "$(dirname "$HTML_LINK")" 2>/dev/null || true
  if [ -e "$HTML_LINK" ] && [ ! -L "$HTML_LINK" ]; then
    log "[switch] $HTML_LINK 是物理目录，迁移为软链（旧目录重命名为 .html.pre-ci 保留）"
    mv -Tf "$HTML_LINK" "${HTML_LINK}.pre-ci" 2>/dev/null || {
      FAIL_REASON="前端目录迁移失败：$HTML_LINK 无法重命名，转人工"; log "$FAIL_REASON" >&2; exit 1
    }
  fi
  ln -sfn "$NEW/html" "$HTML_LINK.tmp" && mv -Tf "$HTML_LINK.tmp" "$HTML_LINK"
  # 【2026-12-04 加固】nginx 容器 bind-mount 的 html 源是「创建容器时的固定版本路径」
  # （如 /opt/aec/releases/<hash>/deploy/aec-p0/html），不随 current 切换。该源本身常是
  # 指向某版本 html 的软链；历史版本被 KEEP_RELEASES 清理后软链断链 → 容器内
  # /usr/share/nginx/html 为空 → web=403（本次实测事故）。每次部署主动探测容器实际
  # 挂载源，若为软链/缺失则重定向到当前版本 $NEW/html，实现前端切换自愈。
  if command -v docker >/dev/null 2>&1 && docker ps --format '{{.Names}}' 2>/dev/null | grep -qx "$NGINX_CONTAINER"; then
    MOUNT_HTML_SRC=$(docker inspect "$NGINX_CONTAINER" \
      --format '{{range .Mounts}}{{if eq .Destination "/usr/share/nginx/html"}}{{.Source}}{{end}}{{end}}' 2>/dev/null)
    if [ -n "$MOUNT_HTML_SRC" ] && [ -d "$NEW/html" ] && [ ! -L "$NEW/html" ]; then
      # 仅当源是软链或不存在时重定向；物理目录不动（避免误删容器内实际数据）。
      if [ -L "$MOUNT_HTML_SRC" ] || [ ! -e "$MOUNT_HTML_SRC" ]; then
        RESOLVED=$(readlink -f "$MOUNT_HTML_SRC" 2>/dev/null || true)
        if [ "$RESOLVED" != "$NEW/html" ]; then
          mkdir -p "$(dirname "$MOUNT_HTML_SRC")" 2>/dev/null || true
          ( sudo -n ln -sfn "$NEW/html" "$MOUNT_HTML_SRC" 2>/dev/null \
            || ln -sfn "$NEW/html" "$MOUNT_HTML_SRC" 2>/dev/null ) \
            && log "[switch] nginx 容器挂载源软链已重定向：$MOUNT_HTML_SRC -> $NEW/html" >&2
        fi
      fi
    fi
    # 【2026-12-04 根治】restart 前先自愈容器实际挂载的 3 个源（html/nginx.conf/certs），
    # 防止版本清理后 nginx.conf 源变空目录导致 "not a directory" → 容器 Exited(127)。
    ensure_nginx_mounts "$NEW/html" "$NEW/deploy/aec-p0/nginx.conf"
    # docker bind-mount 缓存旧 inode，必须 restart 才能看到新版本文件。
    docker restart "$NGINX_CONTAINER" >/dev/null 2>&1 || log "[switch] 警告：nginx 容器重启失败，前端可能仍为旧版本" >&2
  fi
fi
stage_done switch

# 6) 启动：优先 systemd 优雅重启，回退 start-all.sh
log "[start] 启动服务"
USE_SYSTEMD=0
if command -v systemctl >/dev/null 2>&1 && [ -f "$NEW/deploy/aec-p0/setup-systemd.sh" ]; then
  bash "$NEW/deploy/aec-p0/setup-systemd.sh" "$ROOT" > "$LOG_DIR/systemd-$SHA.log" 2>&1 && USE_SYSTEMD=1
fi
if [ "$USE_SYSTEMD" -eq 1 ]; then
  if [ -z "$RESTART_SVCS" ]; then
    log "[start] ui 档位，后端无需重启"
  else
    # P1-09 滚动重启：逐服务 stop→start→等 Actuator 健康 UP 再下一个，网关最后重启。
    # 所需端口：gateway=8099 admin=8100 erp=8101 amazon=8102 amazon-adv=8103 data=8104 gen=8107 ai=8110
    # context-path：admin=/admin erp=/erp amazon=/amazon amazon-adv=/amazonadv data=/mdata gen=/code；gateway/ai 无。
    svc_port() { case "$1" in gateway) echo 8099;; admin) echo 8100;; erp) echo 8101;; amazon) echo 8102;; amazon-adv) echo 8103;; data) echo 8104;; gen) echo 8107;; ai) echo 8110;; *) echo "";; esac; }
    svc_ctx() { case "$1" in admin) echo "/admin";; erp) echo "/erp";; amazon) echo "/amazon";; amazon-adv) echo "/amazonadv";; data) echo "/mdata";; gen) echo "/code";; *) echo "";; esac; }
    order=""; gw=""
    for svc in $RESTART_SVCS; do
      if [ "$svc" = "gateway" ]; then gw="gateway"; else order="$order $svc"; fi
    done
    [ -n "$gw" ] && order="$order $gw"
    for svc in $order; do
      systemctl stop "aec-$svc" 2>/dev/null || true
      systemctl start "aec-$svc" 2>/dev/null || true
      port=$(svc_port "$svc")
      ctx=$(svc_ctx "$svc")
      up=0
      if [ -n "$port" ]; then
        for _i in $(seq 1 45); do
          if curl -s -m 2 "http://127.0.0.1:${port}${ctx}/actuator/health" 2>/dev/null | grep -q '"UP"'; then up=1; break; fi
          sleep 2
        done
      else
        up=1
      fi
      if [ "$svc" = admin ] && [ "$up" = 1 ] && systemctl is-active --quiet aec-admin; then
        rm -f /etc/aec/assistant-restart-pending
      fi
      log "[roll] $svc 重启完成 health=${up}(port=${port:-n/a} ctx=${ctx:-/})"
    done
    log "[start] systemd 滚动重启完成: $order"
  fi
  # 【长期默认关闭】禁用服务即使被历史 unit/手工启动，也在每次部署主动 stop + disable，
  # 确保本次上线后立刻释放内存，且开机不自启。放在重启之后避免被 RESTART 覆盖。
  for svc in ${DISABLED_SVCS:-}; do
    systemctl stop "aec-$svc" >/dev/null 2>&1 || true
    systemctl disable "aec-$svc" >/dev/null 2>&1 || true
  done
  [ -n "${DISABLED_SVCS:-}" ] && log "[start] 已停止并禁用: $DISABLED_SVCS"
else
  # start-all.sh 无法按服务裁剪；ui 档可跳过，其余全量回退。
  if [ -z "$RESTART_SVCS" ]; then
    log "[start] ui 档位且 systemd 不可用，跳过后端重启"
  else
    log "[start] systemd 不可用，回退 start-all.sh 全量启动"
    # 9>&- 关闭部署锁 fd，避免 start-all.sh 内 nohup java 后代继承锁导致下次部署被互斥挡死
    bash "$NEW/deploy/aec-p0/start-all.sh" 9>&- > "$LOG_DIR/start-$SHA.log" 2>&1 || true
  fi
fi
stage_done start

# 7) 轻量健康检查（有上限轮询）
# 注意: nginx 200 只代表前端起来,admin 后端启动要 1-2 分钟,未就绪时 api_login 取不到
# session 会误判 FAIL 触发回滚。额外等 admin 在 nacos 注册健康实例后再验收。
log "[health] 健康验收"
ok=0
for i in $(seq 1 45); do
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 http://127.0.0.1:8080/ 2>/dev/null || echo 000)
  if [ "$code" = "200" ]; then ok=1; break; fi
  sleep 2
done
if [ "$ok" -eq 1 ]; then
  # 【修复 2026-12-04】服务注册在 prod namespace，旧版查 public 恒为 0 → 误判未就绪。
  # 带上 namespaceId=NACOS_NAMESPACE(默认prod)+认证，与验收/服务配置一致。
  # 初始窗口由 180s 延长到 300s（Boot3 首次启动/Quartz 初始化可能更久），
  # 超时输出 admin 进程/JAR/端口/最近日志，便于定位而非盲目回滚。
  admin_ready=0
  for i in $(seq 1 100); do
    inst=$(curl -s --max-time 3 "http://127.0.0.1:8848/nacos/v1/ns/instance/list?serviceName=aec-admin&namespaceId=${NACOS_NS}&groupName=DEFAULT_GROUP${NACOS_TOKEN_Q}" \
      2>/dev/null \
      | python3.11 -c "import sys,json; d=json.load(sys.stdin); print(len([h for h in d.get('hosts',[]) if h.get('healthy')]))" 2>/dev/null || echo 0)
    if [ "${inst:-0}" -gt 0 ] 2>/dev/null; then admin_ready=1; break; fi
    sleep 3
  done
  if [ "$admin_ready" -ne 1 ]; then
    log "[health] 错误：admin 未在 300s 内于 ${NACOS_NS} namespace 注册健康实例，输出诊断：" >&2
    log "[health] admin 进程: $(systemctl is-active aec-admin 2>/dev/null) / pid=$(systemctl show -p MainPID --value aec-admin 2>/dev/null)" >&2
    log "[health] admin 入口: $(readlink -f "$CURRENT/jars/admin-boot.jar" 2>/dev/null || echo "$CURRENT/app-classes/admin")$([ -f "$CURRENT/start-map.json" ] && echo ' (thin-jar/-cp 模式)')" >&2
    log "[health] admin 日志尾: $(tail -3 "$LOG_DIR/releases/$(basename "$(readlink -f "$CURRENT" 2>/dev/null)" 2>/dev/null)/admin.err.log" 2>/dev/null | tr '\n' ' ')" >&2
  fi
fi
stage_done health

# 7.5) 一次性补同步（CA/MX 商品）：仅首次部署触发，marker 幂等，失败不影响部署。
# 9>&- 关闭部署锁 fd，避免后台/重试子进程继承锁导致下次部署被挡死。
if [ -f "$NEW/deploy/aec-p0/backfill-listings-once.sh" ]; then
  bash "$NEW/deploy/aec-p0/backfill-listings-once.sh" "$ROOT" 9>&- \
    >> "$LOG_DIR/backfill-$SHA.log" 2>&1 || true
fi

# 7.6) 调度器自愈（2026-12-17 根治）：每次部署重启后主动对账重建 Quartz 任务并校验。
#      自愈脚本输出 RESULT|quartz_selfheal|... ，并入下方验收统计。
SH_LINES=""
if [ -f "$NEW/deploy/aec-p0/scheduler-selfheal.sh" ]; then
  log "[selfheal] 调度器对账重建"
  SH_LINES=$(bash "$NEW/deploy/aec-p0/scheduler-selfheal.sh" 2>>"$LOG_DIR/scheduler-selfheal-$SHA.log")
fi

# 8) 自动验收（9 项 + 调度器自愈项）
log "[accept] 自动验收"
AC_OK=0
if [ -f "$NEW/deploy/aec-p0/acceptance.sh" ]; then
  ACCEPT_LINES=$(bash "$NEW/deploy/aec-p0/acceptance.sh" 2>&1)
  # 合并调度器自愈结果到验收统计
  if [ -n "$SH_LINES" ]; then
    ACCEPT_LINES="$ACCEPT_LINES
$SH_LINES"
  fi
  echo "$ACCEPT_LINES" | grep '^RESULT|' | while IFS='|' read -r _ item st detail; do
    case "$st" in
      PASS) k=PASS;; FAIL) k=FAIL;; *) k=SKIP;;
    esac
    echo "$k"  # 仅用于逐行统计示意
  done > /dev/null
  # 用 python 精确统计（避免子 shell 计数丢失）
  read -r pc fc sc <<< "$(echo "$ACCEPT_LINES" | python3.11 -c "
import sys
p=f=s=0
for ln in sys.stdin:
    if ln.startswith('RESULT|'):
        st=ln.split('|')[2]
        if st=='PASS': p+=1
        elif st=='FAIL': f+=1
        else: s+=1
print(p,f,s)
")"
  ACCEPT_COUNTS[PASS]=$pc; ACCEPT_COUNTS[FAIL]=$fc; ACCEPT_COUNTS[SKIP]=$sc
  echo "$ACCEPT_LINES" > "$LOG_DIR/acceptance-$SHA.log"
  [ "$fc" -eq 0 ] && AC_OK=1
fi
stage_done accept

# 9) 失败回滚：切回旧版本并重启（数据库不动）
if [ "$ok" -ne 1 ] || [ "$AC_OK" -ne 1 ]; then
  FAIL_REASON="健康检查或验收失败（web=$ok 验收FAIL=${ACCEPT_COUNTS[FAIL]}）"
  log "[rollback] $FAIL_REASON，回滚到旧版本" >&2
  cp -a "$LOG_DIR/start-$SHA.log" "$LOG_DIR/failed-$SHA.log" 2>/dev/null || true
  if [ -n "$OLD_TARGET" ] && [ -d "$OLD_TARGET" ]; then
    ln -sfn "$OLD_TARGET" "$CURRENT.tmp" && mv -Tf "$CURRENT.tmp" "$CURRENT"
    # 前端软链一并回退到旧版本 html
    if [ -d "$OLD_TARGET/html" ] && [ -L "$HTML_LINK" ]; then
      ln -sfn "$OLD_TARGET/html" "$HTML_LINK.tmp" && mv -Tf "$HTML_LINK.tmp" "$HTML_LINK"
    fi
    # 【2026-12-04 加固】回滚同样修正 nginx 容器实际挂载源软链到旧版本 html，
    # 否则回滚后容器挂载源仍指向已切换走的版本 → web=403。
    if command -v docker >/dev/null 2>&1 && docker ps --format '{{.Names}}' 2>/dev/null | grep -qx "$NGINX_CONTAINER"; then
      ROLLBACK_MOUNT_SRC=$(docker inspect "$NGINX_CONTAINER" \
        --format '{{range .Mounts}}{{if eq .Destination "/usr/share/nginx/html"}}{{.Source}}{{end}}{{end}}' 2>/dev/null)
      if [ -n "$ROLLBACK_MOUNT_SRC" ] && [ -d "$OLD_TARGET/html" ] \
         && { [ -L "$ROLLBACK_MOUNT_SRC" ] || [ ! -e "$ROLLBACK_MOUNT_SRC" ]; }; then
        ( sudo -n ln -sfn "$OLD_TARGET/html" "$ROLLBACK_MOUNT_SRC" 2>/dev/null \
          || ln -sfn "$OLD_TARGET/html" "$ROLLBACK_MOUNT_SRC" 2>/dev/null ) || true
      fi
      # 【2026-12-04 根治】回滚同样自愈容器挂载的 3 个源，避免回滚后 nginx.conf 空目录。
      ensure_nginx_mounts "$OLD_TARGET/html" "$OLD_TARGET/deploy/aec-p0/nginx.conf"
      docker restart "$NGINX_CONTAINER" >/dev/null 2>&1 || true
    fi
    if [ "$USE_SYSTEMD" -eq 1 ]; then
      # 【回滚完整性 2026-12-04】先还原切换前备份的 systemd unit，再 daemon-reload，
      # 保证「旧 jar + 旧 unit」配套（否则旧 jar 用新 unit 的 prod/seata/用户/JVM 参数会错配）。
      if [ -d "$UNIT_BAK" ] && [ -n "$(ls -A "$UNIT_BAK" 2>/dev/null)" ]; then
        for uf in "$UNIT_BAK"/aec-*.service; do
          [ -f "$uf" ] && cp -a "$uf" "/etc/systemd/system/$(basename "$uf")"
        done
        systemctl daemon-reload 2>/dev/null || true
        log "[rollback] 已还原切换前的 systemd unit 并 daemon-reload" >&2
      else
        # 兜底：无备份时用旧版本自带的 setup-systemd.sh 重建 unit（仍指向 current=旧版）。
        if [ -f "$OLD_TARGET/deploy/aec-p0/setup-systemd.sh" ]; then
          bash "$OLD_TARGET/deploy/aec-p0/setup-systemd.sh" "$ROOT" > "$LOG_DIR/rollback-systemd-$SHA.log" 2>&1 || true
          log "[rollback] 无 unit 备份，已用旧版 setup-systemd.sh 重建 unit" >&2
        fi
      fi
      # 回滚重启范围与部署一致；ui 档无后端变更则无需回滚后端。
      for svc in $RESTART_SVCS; do
        systemctl stop "aec-$svc" 2>/dev/null || true
        systemctl start "aec-$svc" 2>/dev/null || true
      done
    elif [ -n "$RESTART_SVCS" ]; then
      bash "$OLD_TARGET/deploy/aec-p0/start-all.sh" 9>&- > "$LOG_DIR/rollback-$SHA.log" 2>&1 || true
    fi
    # 回滚后再次检查服务和业务（【2026-12-04】不再只看 web=200：
    # 追加 admin 在 prod namespace 的健康实例 + 登录 session，确认旧版整体环境真正恢复）。
    rb=0
    for i in $(seq 1 30); do
      c=$(curl -s -o /dev/null -w '%{http_code}' --max-time 2 http://127.0.0.1:8080/ 2>/dev/null || echo 000)
      [ "$c" = "200" ] && { rb=1; break; }; sleep 2
    done
    rb_admin=0
    if [ "$rb" -eq 1 ]; then
      for i in $(seq 1 40); do
        ri=$(curl -s --max-time 3 "http://127.0.0.1:8848/nacos/v1/ns/instance/list?serviceName=aec-admin&namespaceId=${NACOS_NS}&groupName=DEFAULT_GROUP${NACOS_TOKEN_Q}" \
          2>/dev/null \
          | python3.11 -c "import sys,json; d=json.load(sys.stdin); print(len([h for h in d.get('hosts',[]) if h.get('healthy')]))" 2>/dev/null || echo 0)
        [ "${ri:-0}" -gt 0 ] 2>/dev/null && { rb_admin=1; break; }
        sleep 3
      done
    fi
    rb_login=0
    if [ "$rb_admin" -eq 1 ]; then
      rs=$(curl -s --max-time 8 -X POST http://127.0.0.1:8080/admin/api/v1/auth/login \
        -H 'Content-Type: application/json' -d '{"account":"1","password":"1"}' 2>/dev/null \
        | python3.11 -c "import sys,json; d=json.load(sys.stdin); print((d.get('data') or {}).get('session') or '')" 2>/dev/null)
      [ -n "$rs" ] && rb_login=1
    fi
    if [ "$rb" -eq 1 ] && [ "$rb_admin" -eq 1 ] && [ "$rb_login" -eq 1 ]; then
      ROLLBACK="true"
      log "[rollback] 已切回 $OLD_TARGET 且健康检查通过（web/admin注册/登录全部恢复）" >&2
    else
      log "[rollback] 已切回 $OLD_TARGET 但验证未全通过（web=$rb admin注册=$rb_admin 登录=$rb_login），需人工介入" >&2
    fi
  else
    log "[rollback] 无旧版本可回退，需人工介入" >&2
  fi
  exit 1
fi

# 10) 版本保留清理：只保留最近 KEEP_RELEASES 个版本，正在运行的版本不删
log "[cleanup] 清理旧版本（保留最近 $KEEP_RELEASES 个）"
# 按版本目录修改时间(即部署时间)倒序保留，避免按 SHA 字典序误删"上一部署版本"（回滚依赖它）
find "$RELEASES" -mindepth 1 -maxdepth 1 -type d -printf '%T@ %p\n' | sort -nr \
  | awk -v keep="$KEEP_RELEASES" 'NR>keep {sub(/^[^ ]+ /,""); print}' | while read -r old; do
  [ "$(readlink -f "$CURRENT")" = "$(readlink -f "$old")" ] && continue
  in_use=false
  if [ "$USE_SYSTEMD" -eq 1 ]; then
    for svc in gateway admin erp amazon amazon-adv finance data gen quote ai; do
      pid=$(systemctl show "aec-$svc" --property=MainPID --value 2>/dev/null || echo 0)
      cwd=$(readlink -f "/proc/$pid/cwd" 2>/dev/null || true)
      case "$cwd" in "$old"|"$old"/*) in_use=true ;; esac
    done
  fi
  # 前端软链若仍指向该版本也不删
  [ "$(readlink -f "$HTML_LINK" 2>/dev/null)" = "$(readlink -f "$old/html" 2>/dev/null)" ] && in_use=true
  # 【2026-12-04 根治】nginx 容器的 bind-mount 源固定在创建时的版本目录
  # （如 ab7eb9aa8d6c/deploy/aec-p0/*），不随 current 切换。若该目录被清理，
  # 下次 docker restart nginx 会因挂载源缺失而 Exited(127) → web=0。
  # 探测容器实际 mount 源，若属于该版本目录则永不删除；其内容由
  # ensure_nginx_mounts 在每次部署 restart 前刷新到当前版本。
  if command -v docker >/dev/null 2>&1 && docker ps --format '{{.Names}}' 2>/dev/null | grep -qx "$NGINX_CONTAINER"; then
    for msrc in $(docker inspect "$NGINX_CONTAINER" \
      --format '{{range .Mounts}}{{if eq .Destination "/usr/share/nginx/html"}}{{.Source}}{{" "}}{{end}}{{if eq .Destination "/etc/nginx/conf.d/default.conf"}}{{.Source}}{{" "}}{{end}}{{if eq .Destination "/etc/letsencrypt/certs"}}{{.Source}}{{" "}}{{end}}{{end}}' 2>/dev/null); do
      case "$msrc" in "$old"|"$old"/*) in_use=true ;; esac
    done
  fi
  [ "$in_use" = "true" ] && continue
  rm -rf "$old" && log "[cleanup] 已删除旧版本 $(basename "$old")"
done
# 临时 bundle 目录与日志轮转（CI 上传的 /tmp/aec-release-<sha> 由本脚本自行清理）
case "$BUNDLE" in
  /tmp/aec-release-*) rm -rf "$BUNDLE" && log "[cleanup] 已删除临时 bundle $BUNDLE" ;;
esac
find "$LOG_DIR" -maxdepth 1 -type f -name 'deployment-report-*' -mtime +30 -delete 2>/dev/null || true

# 10.1) 部署后清理（仅成功路径到达此处；任何单项失败都不影响部署结果）。
#   B) pre-deploy 回滚快照：按名字(含时间戳)倒序保留最近 KEEP_PREDEPLOY 个。
#   A) 一次性历史遗留：旧 release 包 / cutover bundle / .diag / 旧 dist 包 / target 编译产物。
#   红线：跳过本次 BUNDLE 与 current 指向的版本；只删 $CLEAN_HOME 下的历史文件，不碰版本目录/config/DB备份。
log "[cleanup] 部署后清理（pre-deploy 保留最近 $KEEP_PREDEPLOY 个）"
if [ -d "$ROOT/backups" ]; then
  deleted=0
  for old in $(find "$ROOT/backups" -mindepth 1 -maxdepth 1 -type d -name 'pre-deploy-*' | sort -r | tail -n +$((KEEP_PREDEPLOY + 1))); do
    rm -rf "$old" 2>/dev/null && { log "[cleanup] 已删旧快照 $(basename "$old")"; deleted=$((deleted + 1)); } \
      || log "[cleanup] 警告：无法删除 $old（忽略）"
  done
  [ "$deleted" -gt 0 ] && log "[cleanup] 共删除 $deleted 个旧 pre-deploy 快照"
fi
# 历史 release 包（跳过本轮 BUNDLE）
bundle_abs="$(readlink -f "$BUNDLE" 2>/dev/null || echo "$BUNDLE")"
for f in "$CLEAN_HOME"/release-*.tar.gz "$CLEAN_HOME"/release-*.tar.gz.sha256; do
  [ -e "$f" ] || continue
  f_abs="$(readlink -f "$f" 2>/dev/null || echo "$f")"
  [ "$f_abs" = "$bundle_abs" ] && continue
  rm -f "$f" 2>/dev/null && log "[cleanup] 已删历史发布包 $(basename "$f")" || true
done
# 切换遗留 bundle / 旧 fat-jar 快照 / 排障目录 / 旧 dist 包（均幂等）
rm -f "$CLEAN_HOME/.aec-cutover-bundle.tar.gz" 2>/dev/null || true
for d in "$CLEAN_HOME"/aec-cutover-backup-*/release-snapshot; do
  [ -d "$d" ] && rm -rf "$d" 2>/dev/null && log "[cleanup] 已删遗留快照 $d" || true
done
[ -d "$CLEAN_HOME/.diag" ] && rm -rf "$CLEAN_HOME/.diag" 2>/dev/null && log "[cleanup] 已删 .diag" || true
for f in "$CLEAN_HOME"/static.tar.gz "$CLEAN_HOME"/fe-dist.tar.gz "$CLEAN_HOME"/dist-new.tar.gz "$CLEAN_HOME"/tt-dist-new.tar.gz; do
  [ -e "$f" ] && rm -f "$f" 2>/dev/null || true
done
# 源码树编译产物（可重编，生产禁编译无需保留）
[ -d "$CLEAN_HOME/aec-src/aec" ] && find "$CLEAN_HOME/aec-src/aec" -type d -name target -prune -exec rm -rf {} + 2>/dev/null || true
log "[cleanup] 部署后清理完成"

REPORT_RESULT="success"
log "[done] 部署成功：$SHA（报告：$REPORT）"
