#!/usr/bin/env bash
# =============================================================================
# 云电脑（WorkBuddy 沙箱）一键交付：编辑升级 -> 合并远端 -> commit/push -> 构建 -> 传包 -> 部署 -> 验收
# =============================================================================
# 目标：把散落在 README 的手工命令串成一条可复用、幂等、带门禁的链路。
#       服务器零编译红线不变：本脚本所有编译都在云电脑侧完成，服务器只接收+切换。
#
# 用法:
#   bash scripts/cloud-deliver.sh [阶段] [--apply]
#   阶段（默认 all）:
#     onboard    新电脑一键准备：检测/自动安装工具链（JDK17/Maven/Node22/pnpm12/Python+paramiko）、
#                写入受控凭据（/opt/aec/config，600）、随后自动跑 preflight+status；默认 dry-run，--apply 执行
#     preflight  环境/凭据/服务器部署脚本自检，只读
#     sync       git fetch + 合并远端 main（保留双方修改，冲突则停）
#     build      前端 pnpm build + build-release.sh 构建 thin 发布包
#     push       commit（若有改动）+ push（PAT 临时注入）+ 校验 0/0；默认 dry-run 只打印
#     transfer   传 tar.gz + .sha256 到服务器 incoming
#     deploy     服务器 dry-run 校验；--apply 时执行实际切换
#     accept     服务器 acceptance.sh 验收（默认轻量；CHECK_FULL=1 走 --full）
#     clean      清理服务器 incoming 历史发布包（保留最近 N 个，默认 3；回滚不依赖 incoming）
#     config-backup 生成服务器配置版本化快照（绑定当前 release SHA，脱敏清单留档到 deploy/state）
#     rollback   回滚到上一 release（默认 dry-run 列出候选；带 --apply 执行，可 ROLLBACK_TARGET=<sha>）
#     status     只读查看本地/GitHub/服务器三端版本、服务活跃与回滚点
#     all        依次 sync -> config-backup -> build -> push -> transfer -> deploy -> accept
#
# 门禁（--apply）:
#   不带 --apply：push/deploy 只做预演与校验，不写 GitHub、不切生产。默认安全。
#   带 --apply  ：按阶段真正执行 push 与生产切换。
#
# 凭据（均不入库、不回显）:
#   PAT  : 环境变量 AEC_GITHUB_PAT，或 /opt/aec/config/github-pat（600）
#   SSH  : /opt/aec/config/ssh.env（600，导出 AEC_SSH_HOST/USER/PASS/PORT）
#         也可直接由外部环境变量注入（优先级：环境变量 > 受控文件）
#
# 关联脚本（均已存在，勿重复造轮子）:
#   scripts/build-release.sh            云电脑预构建 thin 发布包
#   scripts/preflight-audit.sh          静态问题扫描
#   scripts/ssh_run.py                  paramiko 传输/执行封装
#   deploy/aec-p0/deploy-release.sh     生产端接收（dry-run/--apply）
#   deploy/aec-p0/acceptance.sh         生产端 9+ 项验收
# =============================================================================
set -uo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Python 探测：优先已安装 paramiko 的解释器（3.11 优先，其次 python3），新机器无 3.11 也可用
resolve_python() {
  if [ -n "${PYTHON_BIN:-}" ]; then echo "$PYTHON_BIN"; return; fi
  local c
  for c in python3.11 python3; do
    if command -v "$c" >/dev/null 2>&1 && "$c" -c 'import paramiko' 2>/dev/null; then echo "$(command -v "$c")"; return; fi
  done
  command -v python3.11 || command -v python3 || true
}
PYTHON_BIN="${PYTHON_BIN:-$(resolve_python)}"
CFG="${AEC_CONFIG_DIR:-/opt/aec/config}"
PAT_FILE="$CFG/github-pat"
SSH_ENV_FILE="$CFG/ssh.env"
SG_BRANCH="${AEC_BRANCH:-main}"
SERVER_REMOTE="${AEC_SERVER_REMOTE:-origin}"
INCOMING="/opt/aec/incoming"
APPLY=0

log() { echo "[$(date '+%H:%M:%S')] $*"; }
fail() { echo "[FATAL] $*" >&2; exit 1; }

# 新机器/新克隆可能未配置 git 身份：仅在本仓库设置兜底身份，保证构建时版本戳提交与合并可用
ensure_git_identity() {
  if [ -z "$(git -C "$REPO" config user.email 2>/dev/null || true)" ] || [ -z "$(git -C "$REPO" config user.name 2>/dev/null || true)" ]; then
    git -C "$REPO" config user.email "${AEC_GIT_EMAIL:-devops@aec.local}"
    git -C "$REPO" config user.name "${AEC_GIT_NAME:-AEC DevOps}"
    log "  [git] 未配置提交身份，已为当前仓库设置兜底 identity（可用 AEC_GIT_NAME/AEC_GIT_EMAIL 覆盖）"
  fi
}

# ---- 参数解析 ----
STAGE="all"
for a in "$@"; do
  case "$a" in
    --apply) APPLY=1 ;;
    onboard|preflight|sync|build|push|transfer|deploy|accept|clean|config-backup|rollback|status|all) STAGE="$a" ;;
    -h|--help) sed -n '2,34p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) fail "未知参数: $a" ;;
  esac
done

# ---- 凭据装载（不回显）----
load_pat() {
  [ -n "${AEC_GITHUB_PAT:-}" ] && return
  [ -f "$PAT_FILE" ] && AEC_GITHUB_PAT="$(tr -d '\r\n' < "$PAT_FILE")"
  [ -n "${AEC_GITHUB_PAT:-}" ] || fail "缺少 GitHub PAT：设置 AEC_GITHUB_PAT 或 $PAT_FILE"
}
load_ssh() {
  if [ -f "$SSH_ENV_FILE" ]; then
    set -a; . "$SSH_ENV_FILE"; set +a
  fi
  : "${AEC_SSH_HOST:=43.143.28.153}" "${AEC_SSH_USER:=ubuntu}" "${AEC_SSH_PORT:=22}"
  : "${AEC_SSH_PASS:?缺少 AEC_SSH_PASS：设置环境变量或 $SSH_ENV_FILE}"
  export AEC_SSH_HOST AEC_SSH_USER AEC_SSH_PORT AEC_SSH_PASS
}
ssh_exec() {
  [ -n "$PYTHON_BIN" ] || fail "未找到 python3 / python3.11"
  case "${1:-}" in
    test|put|run) "$PYTHON_BIN" "$REPO/scripts/ssh_run.py" "$@" ;;
    *)            "$PYTHON_BIN" "$REPO/scripts/ssh_run.py" run "$@" ;;
  esac
}
git_remote_with_pat() {
  # token 临时注入 URL，不写入 git config；用完即弃
  echo "https://x-access-token:${AEC_GITHUB_PAT}@github.com/75865162-eng/AEC.git"
}

# ---- 阶段实现 ----
# ---- onboard：新电脑一键准备 ----
# 以 root 或免密 sudo 执行；失败返回非 0，由调用方给出人工命令
as_root() {
  if [ "$(id -u)" -eq 0 ]; then "$@"
  elif command -v sudo >/dev/null 2>&1 && sudo -n true 2>/dev/null; then sudo -n "$@"
  else return 127; fi
}

apt_install() {
  local pkgs=("$@") missing_pkgs=() p
  command -v apt-get >/dev/null 2>&1 || return 1
  # 已安装的包跳过，减少耗时
  for p in "${pkgs[@]}"; do
    if command -v dpkg >/dev/null 2>&1 && dpkg -s "$p" >/dev/null 2>&1; then :; else missing_pkgs+=("$p"); fi
  done
  [ "${#missing_pkgs[@]}" -eq 0 ] && return 0
  log "  [install] apt-get: ${missing_pkgs[*]}"
  DEBIAN_FRONTEND=noninteractive as_root apt-get update -qq || return 1
  DEBIAN_FRONTEND=noninteractive as_root apt-get install -y -qq "${missing_pkgs[@]}" || return 1
}

install_toolchain() {
  local need_apt=()
  # 基础命令
  for c in git curl tar unzip; do
    case "$c" in
      git) command -v git >/dev/null || need_apt+=(git) ;;
      curl) command -v curl >/dev/null || need_apt+=(curl) ;;
      tar) command -v tar >/dev/null || need_apt+=(tar) ;;
      unzip) command -v unzip >/dev/null || need_apt+=(unzip) ;;
    esac
  done
  # Python3 + pip
  if ! command -v python3 >/dev/null 2>&1; then need_apt+=(python3 python3-pip); fi
  if ! python3 -m pip --version >/dev/null 2>&1 && ! python3.11 -m pip --version >/dev/null 2>&1; then
    need_apt+=(python3-pip)
  fi
  # JDK17 / Maven
  local jh; jh="$(detect_java_home 2>/dev/null || true)"
  [ -n "$jh" ] || need_apt+=(openjdk-17-jdk)
  command -v mvn >/dev/null 2>&1 || need_apt+=(maven)
  if [ "${#need_apt[@]}" -gt 0 ]; then
    apt_install "${need_apt[@]}" || {
      log "  [WARN] apt 自动安装失败（可能需要 sudo 权限或网络）"
      return 1
    }
  fi

  # Node 22
  local nv_major=0
  if command -v node >/dev/null 2>&1; then
    nv_major="$(node -v | sed 's/^v//' | cut -d. -f1)"
  fi
  if [ "${nv_major:-0}" -lt 22 ] 2>/dev/null; then
    log "  [install] Node 22（NodeSource）"
    if command -v apt-get >/dev/null 2>&1 && command -v curl >/dev/null 2>&1; then
      curl -fsSL https://deb.nodesource.com/setup_22.x | as_root bash - >/dev/null 2>&1 \
        && DEBIAN_FRONTEND=noninteractive as_root apt-get install -y -qq nodejs \
        || { log "  [WARN] Node 22 自动安装失败"; return 1; }
    else
      log "  [WARN] 无 apt-get/curl，无法自动安装 Node 22"; return 1
    fi
  fi

  # pnpm 12
  local pv_major=0
  if command -v pnpm >/dev/null 2>&1; then
    pv_major="$(pnpm -v 2>/dev/null | cut -d. -f1)"
  fi
  if [ "${pv_major:-0}" -lt 12 ] 2>/dev/null; then
    log "  [install] pnpm@12"
    ( npm install -g pnpm@12 >/dev/null 2>&1 || as_root npm install -g pnpm@12 >/dev/null 2>&1 ) \
      || { log "  [WARN] pnpm@12 自动安装失败"; return 1; }
  fi

  # paramiko（安装到实际会被使用的解释器）
  local py installed=0
  for py in python3.11 python3; do
    command -v "$py" >/dev/null 2>&1 || continue
    if "$py" -c 'import paramiko' 2>/dev/null; then installed=1; continue; fi
    log "  [install] paramiko ($py)"
    ( "$py" -m pip install -q --break-system-packages paramiko 2>/dev/null \
      || as_root "$py" -m pip install -q --break-system-packages paramiko 2>/dev/null \
      || "$py" -m pip install -q paramiko 2>/dev/null \
      || as_root "$py" -m pip install -q paramiko 2>/dev/null ) && installed=1 || true
  done
  [ "$installed" -eq 1 ] || { log "  [WARN] paramiko 自动安装失败"; return 1; }
  return 0
}

# 读取 KEY=VALUE 文件中的值（兼容 raw / 单引号 / 双引号）
cfg_get() {
  local file="$1" key="$2" v
  [ -f "$file" ] || return 0
  v="$(sed -n "s/^${key}=//p" "$file" 2>/dev/null | tail -1)"
  v="${v#\'}"; v="${v%\'}"; v="${v#\"}"; v="${v%\"}"
  printf '%s' "$v"
}

write_secret_file() {  # write_secret_file <path> <content>
  local path="$1" content="$2" tmp
  tmp="$(mktemp)"; chmod 600 "$tmp"
  printf '%s' "$content" > "$tmp"
  if [ -w "$(dirname "$path")" ]; then
    install -m 600 "$tmp" "$path"
  else
    as_root install -m 600 -o "$(id -un)" -g "$(id -gn)" "$tmp" "$path" \
      || as_root install -m 600 "$tmp" "$path"
  fi
  local rc=$?
  rm -f "$tmp"
  return $rc
}

ask_secret() {  # 仅在交互终端提示输入（不回显）
  local prompt="$1" v=""
  if [ -t 0 ]; then
    read -r -s -p "$prompt" v
    echo >&2
  fi
  printf '%s' "$v"
}

setup_credentials() {
  local host user port pass pat existing_pass existing_pat
  host="${AEC_SSH_HOST:-$(cfg_get "$SSH_ENV_FILE" AEC_SSH_HOST)}"; host="${host:-43.143.28.153}"
  user="${AEC_SSH_USER:-$(cfg_get "$SSH_ENV_FILE" AEC_SSH_USER)}"; user="${user:-ubuntu}"
  port="${AEC_SSH_PORT:-$(cfg_get "$SSH_ENV_FILE" AEC_SSH_PORT)}"; port="${port:-22}"

  # 目录
  if [ ! -d "$CFG" ]; then
    if [ "$APPLY" -eq 1 ]; then
      install -d -m 700 -o "$(id -un)" -g "$(id -gn)" "$CFG" 2>/dev/null \
        || as_root install -d -m 700 -o "$(id -un)" -g "$(id -gn)" "$CFG" \
        || fail "无法创建 $CFG（需要 root 或免密 sudo）"
    fi
  elif [ "$APPLY" -eq 1 ] && [ ! -w "$CFG" ]; then
    as_root chown "$(id -un):$(id -gn)" "$CFG" 2>/dev/null || true
    chmod 700 "$CFG" 2>/dev/null || as_root chmod 700 "$CFG" 2>/dev/null || true
  fi

  # GitHub PAT
  existing_pat=""
  [ -f "$PAT_FILE" ] && existing_pat="$(tr -d '\r\n' < "$PAT_FILE" 2>/dev/null || true)"
  pat="${AEC_GITHUB_PAT:-$existing_pat}"
  if [ -z "$pat" ] && [ "$APPLY" -eq 1 ]; then
    pat="$(ask_secret '请输入 GitHub PAT（输入不回显）: ')"
  fi

  # SSH 口令
  existing_pass="$(cfg_get "$SSH_ENV_FILE" AEC_SSH_PASS)"
  pass="${AEC_SSH_PASS:-$existing_pass}"
  if [ -z "$pass" ] && [ "$APPLY" -eq 1 ]; then
    pass="$(ask_secret "请输入服务器 ${user}@${host} 登录口令（输入不回显）: ")"
  fi

  if [ "$APPLY" -ne 1 ]; then
    [ -n "$pat" ] && echo "  [OK] GitHub PAT 已提供（现有文件或环境变量）" \
      || echo "  [FAIL] 缺少 GitHub PAT：设置 AEC_GITHUB_PAT 或交互执行 onboard --apply"
    [ -n "$pass" ] && echo "  [OK] SSH 口令已提供（现有文件或环境变量）" \
      || echo "  [FAIL] 缺少 SSH 口令：设置 AEC_SSH_PASS 或交互执行 onboard --apply"
    [ -n "$pat" ] && [ -n "$pass" ]
    return $?
  fi

  # 写入（仅当缺失或由环境变量显式覆盖时；不改动已有有效凭据）
  if [ -z "$existing_pat" ] || { [ -n "${AEC_GITHUB_PAT:-}" ] && [ "$AEC_GITHUB_PAT" != "$existing_pat" ]; }; then
    [ -n "$pat" ] || fail "缺少 GitHub PAT（设置 AEC_GITHUB_PAT 或交互执行）"
    write_secret_file "$PAT_FILE" "$pat" || fail "写入 $PAT_FILE 失败"
    log "  [OK] 已写入 $PAT_FILE（600）"
  else
    log "  [OK] 复用已有 $PAT_FILE"
  fi

  if [ -z "$existing_pass" ] || [ "$host" != "$(cfg_get "$SSH_ENV_FILE" AEC_SSH_HOST)" ] \
     || [ "$user" != "$(cfg_get "$SSH_ENV_FILE" AEC_SSH_USER)" ] \
     || [ "$port" != "$(cfg_get "$SSH_ENV_FILE" AEC_SSH_PORT)" ] \
     || { [ -n "${AEC_SSH_PASS:-}" ] && [ "$AEC_SSH_PASS" != "$existing_pass" ]; }; then
    [ -n "$pass" ] || fail "缺少 SSH 口令（设置 AEC_SSH_PASS 或交互执行）"
    local esc; esc="$(printf '%s' "$pass" | sed "s/'/'\\\\''/g")"
    write_secret_file "$SSH_ENV_FILE" "$(printf "AEC_SSH_HOST=%s\nAEC_SSH_USER=%s\nAEC_SSH_PORT=%s\nAEC_SSH_PASS='%s'\n" "$host" "$user" "$port" "$esc")" \
      || fail "写入 $SSH_ENV_FILE 失败"
    log "  [OK] 已写入 $SSH_ENV_FILE（600）"
  else
    log "  [OK] 复用已有 $SSH_ENV_FILE"
  fi
  chmod 600 "$PAT_FILE" "$SSH_ENV_FILE" 2>/dev/null || as_root chmod 600 "$PAT_FILE" "$SSH_ENV_FILE" 2>/dev/null || true
  chmod 700 "$CFG" 2>/dev/null || true
  # 导出供后续校验
  AEC_GITHUB_PAT="$pat"; AEC_SSH_PASS="$pass"; AEC_SSH_HOST="$host"; AEC_SSH_USER="$user"; AEC_SSH_PORT="$port"
  export AEC_GITHUB_PAT AEC_SSH_PASS AEC_SSH_HOST AEC_SSH_USER AEC_SSH_PORT
  return 0
}

stage_onboard() {
  log "=== onboard: 新电脑一键准备（工具链 + 凭据 + 自检）apply=$APPLY ==="
  local need_install=0
  # 工具链体检
  for c in git curl tar unzip mvn; do
    if command -v "$c" >/dev/null 2>&1; then echo "  [OK] $c"
    else echo "  [MISS] $c"; need_install=1; fi
  done
  local jh; jh="$(detect_java_home 2>/dev/null || true)"
  if [ -n "$jh" ]; then echo "  [OK] JDK17 $jh"
  else echo "  [MISS] JDK17"; need_install=1; fi
  local nv=0; command -v node >/dev/null 2>&1 && nv="$(node -v | sed 's/^v//' | cut -d. -f1)"
  if [ "${nv:-0}" -ge 22 ] 2>/dev/null; then echo "  [OK] node $(node -v)"
  else echo "  [MISS] Node 22（当前 ${nv:+v$nv}）"; need_install=1; fi
  local pv=0; command -v pnpm >/dev/null 2>&1 && pv="$(pnpm -v 2>/dev/null | cut -d. -f1)"
  if [ "${pv:-0}" -ge 12 ] 2>/dev/null; then echo "  [OK] pnpm $(pnpm -v)"
  else echo "  [MISS] pnpm 12（当前 $(pnpm -v 2>/dev/null || echo 无)）"; need_install=1; fi
  local has_py=0
  for c in python3.11 python3; do
    if command -v "$c" >/dev/null 2>&1 && "$c" -c 'import paramiko' 2>/dev/null; then
      echo "  [OK] $(command -v "$c") + paramiko"; has_py=1; break
    fi
  done
  [ "$has_py" -eq 1 ] || { echo "  [MISS] Python + paramiko"; need_install=1; }

  if [ "$APPLY" -ne 1 ]; then
    if [ "$need_install" -eq 1 ]; then
      log "  [DRY-RUN] 检测到缺失项；执行 bash scripts/cloud-deliver.sh onboard --apply 自动安装"
    fi
    setup_credentials || true
    if [ "$need_install" -eq 0 ] && [ -f "$PAT_FILE" ] && [ -f "$SSH_ENV_FILE" ]; then
      log "  [DRY-RUN] 工具链与凭据已就绪，执行只读 preflight 复核"
      stage_preflight || return 1
    else
      log "  [DRY-RUN] 尚未就绪；带 --apply 完成准备后自动运行 preflight 与 status"
      return 1
    fi
    return 0
  fi

  if [ "$need_install" -eq 1 ]; then
    log "--- 安装缺失工具链 ---"
    install_toolchain || log "  [WARN] 部分工具自动安装未成功，下面自检会指出缺失项"
  fi
  ensure_git_identity
  setup_credentials || fail "凭据写入失败"
  log "--- 自检（preflight）---"
  stage_preflight || fail "onboard 未通过：请按上面 [FAIL] 提示处理后重试"
  log "--- 三端状态（status）---"
  stage_status
  log "  [OK] 新电脑已就绪：现在可以执行 bash scripts/cloud-deliver.sh all --apply"
}

stage_preflight() {
  log "=== preflight 自检 ==="
  local rc=0
  command -v git >/dev/null && echo "  [OK] git" || { echo "  [FAIL] git（可执行 bash scripts/cloud-deliver.sh onboard --apply 自动安装）"; rc=1; }
  command -v mvn >/dev/null && echo "  [OK] mvn" || { echo "  [FAIL] mvn（sudo apt install -y maven，或执行 onboard --apply）"; rc=1; }
  if command -v pnpm >/dev/null; then
    local pv; pv="$(pnpm -v 2>/dev/null || echo 0)"
    if [ "${pv%%.*}" -ge 12 ] 2>/dev/null; then echo "  [OK] pnpm $pv"
    else echo "  [FAIL] pnpm $pv（需要 pnpm 12；执行 npm i -g pnpm@12 或 bash scripts/cloud-deliver.sh onboard --apply）"; rc=1; fi
  else echo "  [FAIL] pnpm（需要 pnpm 12；执行 npm i -g pnpm@12 或 bash scripts/cloud-deliver.sh onboard --apply）"; rc=1; fi
  if command -v node >/dev/null; then
    local nv; nv="$(node -v | sed 's/^v//')"
    if [ "${nv%%.*}" -ge 22 ] 2>/dev/null; then echo "  [OK] node v$nv"
    else echo "  [FAIL] node v$nv（需要 Node 22；执行 bash scripts/cloud-deliver.sh onboard --apply 自动安装）"; rc=1; fi
  else echo "  [FAIL] node（需要 Node 22；执行 bash scripts/cloud-deliver.sh onboard --apply 自动安装）"; rc=1; fi
  local jh; jh="$(detect_java_home 2>/dev/null || true)"
  if [ -n "$jh" ] && [ -x "$jh/bin/javac" ]; then echo "  [OK] JDK $("$jh/bin/java" -version 2>&1 | head -1 | sed -E 's/.*version "([^"]+)".*/\1/') $jh"
  else echo "  [FAIL] 未找到 JDK17（sudo apt install -y openjdk-17-jdk，或执行 onboard --apply；也可 export JAVA_HOME=...）"; rc=1; fi
  if [ -n "$PYTHON_BIN" ]; then
    "$PYTHON_BIN" -c 'import paramiko' 2>/dev/null && echo "  [OK] $PYTHON_BIN + paramiko" \
      || { echo "  [FAIL] 缺少 paramiko：$PYTHON_BIN -m pip install paramiko --break-system-packages（或执行 onboard --apply）"; rc=1; }
  else echo "  [FAIL] 未找到 python3（需 python3 + paramiko）"; rc=1; fi
  # 静态问题扫描（失败仅告警，交由人工确认，不阻断）
  bash "$REPO/scripts/preflight-audit.sh" "$REPO" >/tmp/aec-preflight-audit.log 2>&1 \
    && echo "  [OK] preflight-audit 静态扫描" \
    || echo "  [WARN] preflight-audit 有问题，详见 /tmp/aec-preflight-audit.log"
  # 磁盘
  local avail; avail="$(df -Pk "$REPO" | awk 'NR>1{print $4}')"
  echo "  [INFO] 可用磁盘 $(( ${avail:-0} / 1024 / 1024 ))G（构建建议 ≥ 10G）"
  # 凭据连通性（只读）
  load_pat
  local code
  code=$(curl -s -o /dev/null -w '%{http_code}' -m 20 -H "Authorization: Bearer $AEC_GITHUB_PAT" https://api.github.com/user 2>/dev/null || echo 000)
  [ "$code" = "200" ] && echo "  [OK] GitHub PAT 有效" || { echo "  [FAIL] GitHub PAT 无效(HTTP $code)"; rc=1; }
  load_ssh
  ssh_exec test >/dev/null 2>&1 && echo "  [OK] SSH 连通 $AEC_SSH_HOST" || { echo "  [FAIL] SSH 不通"; rc=1; }
  # 服务器端部署脚本与磁盘（部署脚本随 current 版本目录分发，不在 /opt/aec/deploy 根下）
  local srv_ok srv_df
  srv_ok="$(ssh_exec 'for p in /opt/aec/current/deploy/aec-p0/deploy-release.sh /opt/aec/current/deploy/aec-p0/server-deploy.sh /opt/aec/current/deploy/aec-p0/acceptance.sh; do [ -f "$p" ] || { echo "MISSING $p"; exit 1; }; done; echo OK' 2>&1 | tail -1)"
  if [ "$srv_ok" = "OK" ]; then echo "  [OK] 服务器部署脚本就绪"; else echo "  [FAIL] 服务器部署脚本缺失: $srv_ok"; rc=1; fi
  srv_df="$(ssh_exec 'df -Pk /opt/aec | awk "NR==2{print \$4}"' 2>/dev/null | tail -1)"
  case "$srv_df" in ''|*[!0-9]*) srv_df=0 ;; esac
  echo "  [INFO] 服务器 /opt/aec 可用磁盘 $(( srv_df / 1024 / 1024 ))G（部署建议 ≥ 5G）"
  [ "$srv_df" -ge 5242880 ] || { echo "  [FAIL] 服务器磁盘不足 5G"; rc=1; }
  echo "  [INFO] 远端同步: $(git -C "$REPO" rev-list --left-right --count HEAD...@{u} 2>/dev/null || echo 'n/a') (ahead/behind)"
  return $rc
}

stage_sync() {
  log "=== sync: fetch + 合并远端 $SG_BRANCH（保留双方） ==="
  cd "$REPO" || fail "无法进入 $REPO"
  ensure_git_identity
  [ -z "$(git status --porcelain)" ] || fail "工作区不干净，合并前请先 commit 或 stash 本地改动"
  git fetch "$SERVER_REMOTE" "$SG_BRANCH" || fail "fetch 失败"
  local before; before="$(git rev-parse HEAD)"
  if ! git merge --no-edit --no-ff "$SERVER_REMOTE/$SG_BRANCH"; then
    local unmerged f ok_generated=1
    unmerged="$(git diff --name-only --diff-filter=U 2>/dev/null | tr '\n' ' ' | sed 's/ *$//')"
    # 生成文件（vite 版本戳 / 配置快照脱敏清单）每次构建/交付都会重写，双方各自提交必然冲突；
    # 仅当冲突文件全部属于生成文件时自动取远端版本并完成合并，其余冲突仍中止。
    while IFS= read -r f; do
      [ -n "$f" ] || continue
      case "$f" in
        aec/aec-ui/public/version.json|deploy/state/config-snapshots/latest.json) ;;
        *) ok_generated=0 ;;
      esac
    done <<EOF
$(git diff --name-only --diff-filter=U 2>/dev/null)
EOF
    if [ "$ok_generated" -eq 1 ] && [ -n "$unmerged" ]; then
      git diff --name-only --diff-filter=U -z | xargs -0 -r git checkout --theirs -- \
        && git diff --name-only --diff-filter=U -z | xargs -0 -r git add -- \
        && git commit --no-edit -m "Merge remote-tracking branch '$SERVER_REMOTE/$SG_BRANCH'（生成文件自动取远端：$unmerged）" \
        || { git merge --abort 2>/dev/null || true; fail "生成文件冲突自动解决失败"; }
      log "  [sync] 仅生成文件冲突（$unmerged），已自动取远端版本并完成合并"
    else
      git merge --abort 2>/dev/null || true
      fail "合并冲突（${unmerged:-未知文件}）：请手动解决后重跑"
    fi
  fi
  local after; after="$(git rev-parse HEAD)"
  log "  HEAD $before -> $after（远端变更已并入，本地提交保留）"
}

detect_java_home() {
  if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then echo "$JAVA_HOME"; return; fi
  local d
  d="$(ls -1d /root/.sdkman/candidates/java/*-tem 2>/dev/null | sort | tail -1)"
  [ -n "$d" ] && { echo "$d"; return; }
  for d in /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-17-openjdk /usr/lib/jvm/java-17-openjdk-*; do
    [ -x "$d/bin/javac" ] && { echo "$d"; return; }
  done
  fail "未找到 JDK17，请设置 JAVA_HOME（例如 export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64）"
}

stage_build() {
  log "=== build: 前端 dist + thin 发布包（云电脑编译，服务器零编译） ==="
  cd "$REPO" || fail "cd repo 失败"
  ensure_git_identity
  export JAVA_HOME="$(detect_java_home)"
  export PATH="$JAVA_HOME/bin:$PATH"
  log "  JAVA_HOME=$JAVA_HOME"
  log "  [ui] pnpm install + build"
  # pnpm v12 默认拒绝未审批的依赖构建脚本；仅放行锁文件内必需的 3 个（不修改 package.json）
  ( cd "$REPO/aec/aec-ui" \
      && NODE_OPTIONS="--max-old-space-size=6144" pnpm install --frozen-lockfile \
           --allow-build @parcel/watcher --allow-build core-js --allow-build esbuild \
      && NODE_OPTIONS="--max-old-space-size=6144" pnpm run build ) \
    || fail "前端构建失败"
  # vite 构建会刷新 public/version.json（前端版本戳）；build-release.sh 要求工作区干净，
  # 且发布包 manifest 记录构建时 HEAD，故在此把版本戳提交为独立提交，保证产物可追溯。
  if ! git -C "$REPO" diff --quiet -- aec/aec-ui/public/version.json 2>/dev/null; then
    git -C "$REPO" add aec/aec-ui/public/version.json
    git -C "$REPO" commit -m "chore(ui): 刷新前端版本戳 $(date '+%Y%m%d-%H%M%S')" >/dev/null \
      || fail "提交前端版本戳失败"
    log "  [ui] 已提交版本戳: $(git -C "$REPO" rev-parse --short HEAD)"
  fi
  log "  [release] build-release.sh"
  bash "$REPO/scripts/build-release.sh" || fail "发布包构建失败"
  local tar; tar="$(ls -1t "$REPO"/artifacts/release-*.tar.gz 2>/dev/null | head -1)"
  [ -n "$tar" ] || fail "未找到发布包 tar.gz"
  log "  [OK] 发布包: $tar ($(du -sh "$tar" | cut -f1))"
  echo "$tar" > /tmp/aec-release-tar
}

stage_push() {
  log "=== push: commit + push + 校验同步 ==="
  cd "$REPO" || fail "cd repo 失败"
  ensure_git_identity
  load_pat
  local dirty; dirty="$(git status --porcelain)"
  if [ -n "$dirty" ]; then
    local msg="${AEC_COMMIT_MSG:-chore: cloud-deliver 自动提交 $(date '+%Y%m%d-%H%M%S')}"
    log "  提交本地改动: $msg"
    git add -A || fail "git add 失败"
    git commit -m "$msg" || fail "git commit 失败"
  else
    log "  工作区干净，无新提交"
  fi
  local url; url="$(git_remote_with_pat)"
  if [ "$APPLY" -ne 1 ]; then
    log "  [DRY-RUN] 不推送。将执行: git push <origin-with-pat> HEAD:$SG_BRANCH（--apply 生效）"
    return 0
  fi
  log "  推送到 $SG_BRANCH"
  GIT_TERMINAL_PROMPT=0 git push "$url" "HEAD:$SG_BRANCH" \
    || fail "push 失败"
  git fetch "$SERVER_REMOTE" "$SG_BRANCH" >/dev/null 2>&1
  local sync; sync="$(git rev-list --left-right --count HEAD...@{u} 2>/dev/null)"
  [ "$sync" = "0	0" ] || fail "push 后未同步（ahead/behind=$sync）"
  log "  [OK] 远端同步 0/0"
}

stage_transfer() {
  log "=== transfer: 传发布包到服务器 incoming ==="
  load_ssh
  local tar; tar="$(cat /tmp/aec-release-tar 2>/dev/null)"
  [ -n "$tar" ] && [ -f "$tar" ] || tar="$(ls -1t "$REPO"/artifacts/release-*.tar.gz 2>/dev/null | head -1)"
  [ -n "$tar" ] || fail "无发布包可传，请先 build"
  local base; base="$(basename "$tar")"
  ssh_exec put "$tar" "$INCOMING/$base" || fail "上传 tar.gz 失败"
  [ -f "$tar.sha256" ] && ssh_exec put "$tar.sha256" "$INCOMING/$base.sha256"
  echo "$base" > /tmp/aec-release-name
  log "  [OK] 已传 $base"
}

stage_deploy() {
  log "=== deploy: 服务器接收部署 ==="
  load_ssh
  local base; base="$(cat /tmp/aec-release-name 2>/dev/null)"
  [ -n "$base" ] || fail "无发布包名，请先 transfer"
  log "  [dry-run] 校验+预检（不切换不重启）"
  ssh_exec "sudo -n bash /opt/aec/current/deploy/aec-p0/deploy-release.sh $INCOMING/$base" \
    || fail "服务器 dry-run 失败"
  if [ "$APPLY" -ne 1 ]; then
    log "  [DRY-RUN] 预检通过；未切换。带 --apply 执行实际部署"
    return 0
  fi
  log "  [apply] 实际切换 + 重启 + 自愈 + 验收"
  ssh_exec "sudo -n bash /opt/aec/current/deploy/aec-p0/deploy-release.sh $INCOMING/$base --apply" \
    || fail "服务器部署失败（deploy-release 会按设计回滚）"
  log "  [OK] 部署完成"
  # 部署成功后清理 incoming 历史包（保留最近 N 个；回滚用 /opt/aec/releases 版本目录与 backups，不依赖 incoming）
  stage_clean
}

stage_clean() {
  log "=== clean: 清理服务器 incoming 历史发布包（保留最近 ${INCOMING_KEEP:-3} 个） ==="
  load_ssh
  local keep="${INCOMING_KEEP:-3}"
  local out
  out="$(ssh_exec "cd $INCOMING 2>/dev/null || exit 0; ls -1t release-*.tar.gz 2>/dev/null | tail -n +$((keep+1)) | while IFS= read -r f; do sudo -n rm -f -- \"\$f\" \"\$f.sha256\" 2>/dev/null || rm -f -- \"\$f\" \"\$f.sha256\" 2>/dev/null; done; find $INCOMING -maxdepth 1 -type d -name 'release-*' -mmin +60 -exec sudo -n rm -rf {} + 2>/dev/null || true; echo \"[cleanup] incoming: \$(du -sh $INCOMING 2>/dev/null | cut -f1) / \$(ls -1 $INCOMING 2>/dev/null | wc -l) 项；保留最近 $keep 个包\"" 2>&1)"
  echo "$out" | tail -3
}

stage_config_backup() {
  log "=== config-backup: 服务器配置版本化快照（绑定当前 release） ==="
  load_ssh
  # 脚本随当前版本分发；若 current 版本尚无该脚本（首次上线），临时上传到 incoming 执行
  local remote_script="/opt/aec/current/deploy/aec-p0/config-snapshot.sh"
  local have
  have="$(ssh_exec "test -f $remote_script && echo yes || echo no" 2>/dev/null | tail -1)"
  if [ "$have" != "yes" ]; then
    ssh_exec put "$REPO/deploy/aec-p0/config-snapshot.sh" "$INCOMING/config-snapshot.sh" >/dev/null || fail "上传 config-snapshot.sh 失败"
    remote_script="$INCOMING/config-snapshot.sh"
  fi
  local out; out="$(ssh_exec "sudo -n bash $remote_script ${CONFIG_SNAPSHOT_KEEP:-10}" 2>&1)"
  [ "$remote_script" = "$INCOMING/config-snapshot.sh" ] && ssh_exec "rm -f $INCOMING/config-snapshot.sh" >/dev/null 2>&1 || true
  local dir; dir="$(echo "$out" | sed -n 's/^SNAPSHOT_DIR=//p' | tail -1)"
  [ -n "$dir" ] || { echo "$out" | tail -20; fail "配置快照失败"; }
  log "  [OK] 快照目录: $dir"
  # 脱敏 manifest 留档到仓库（不含任何明文配置值）
  local mf; mf="$(echo "$out" | sed -n '/^MANIFEST_BEGIN$/,/^MANIFEST_END$/{/^MANIFEST_/d;p;}')"
  if [ -n "$mf" ]; then
    mkdir -p "$REPO/deploy/state/config-snapshots"
    echo "$mf" > "$REPO/deploy/state/config-snapshots/latest.json"
    if git -C "$REPO" rev-parse --git-dir >/dev/null 2>&1 && ! git -C "$REPO" diff --quiet -- deploy/state/config-snapshots/latest.json 2>/dev/null; then
      git -C "$REPO" add deploy/state/config-snapshots/latest.json
      git -C "$REPO" commit -m "chore(config): 配置快照脱敏清单 $(date '+%Y%m%d-%H%M%S')" >/dev/null || true
      log "  [OK] 已提交脱敏清单 $(git -C "$REPO" rev-parse --short HEAD)"
    fi
    log "  [OK] 脱敏清单位于 deploy/state/config-snapshots/latest.json（不含明文；明文快照仅存服务器 700 目录）"
  fi
}

stage_rollback() {
  log "=== rollback: 回滚到历史 release（默认 dry-run；--apply 执行） ==="
  load_ssh
  local remote_script="/opt/aec/current/deploy/aec-p0/rollback.sh"
  local have
  have="$(ssh_exec "test -f $remote_script && echo yes || echo no" 2>/dev/null | tail -1)"
  [ "$have" = "yes" ] || fail "当前版本缺少 rollback.sh，无法回滚（需先部署含该脚本的版本）"
  local args=""
  [ -n "${ROLLBACK_TARGET:-}" ] && args="$ROLLBACK_TARGET"
  if [ "$APPLY" -eq 1 ]; then
    local out; out="$(ssh_exec "sudo -n bash $remote_script --apply $args" 2>&1)" || {
      echo "$out" | tail -40; fail "回滚失败"; }
    echo "$out" | grep -E '^\[.*\] (当前版本|回滚目标|回滚完成)|^\[rollback\]|^\[deploy\]|^\[switch\]|^\[health\]' | tail -30
    log "  [OK] 回滚完成"
  else
    local out; out="$(ssh_exec "sudo -n bash $remote_script $args" 2>&1)" || {
      echo "$out" | tail -20; fail "回滚预检失败"; }
    echo "$out" | tail -25
    log "  [DRY-RUN] 仅列出候选；带 --apply 执行实际回滚"
  fi
}

stage_status() {
  log "=== status: 本地 / GitHub / 服务器 三端状态（只读） ==="
  load_ssh
  local local_sha remote_sha
  local_sha="$(git -C "$REPO" rev-parse --short=12 HEAD)"
  remote_sha="$(git -C "$REPO" ls-remote origin "refs/heads/$SG_BRANCH" 2>/dev/null | awk '{print substr($1,1,12)}')"
  echo "  local  : $local_sha  $(git -C "$REPO" log -1 --format='%s' | cut -c1-70)"
  echo "  github : ${remote_sha:-查询失败}"
  echo "  ahead/behind (local...origin): $(git -C "$REPO" rev-list --left-right --count HEAD...@{u} 2>/dev/null || echo 'n/a')"
  [ -n "$(git -C "$REPO" status --porcelain)" ] && echo "  worktree: 有未提交改动" || echo "  worktree: 干净"
  ssh_exec 'echo -n "  server : "; readlink -f /opt/aec/current; echo -n "  release: "; grep -oE "\"commit\": *\"[0-9a-f]{12}" /opt/aec/current/release.json 2>/dev/null | head -1 | cut -d"\"" -f4; echo -n "  services: "; systemctl is-active aec-gateway aec-admin aec-erp aec-amazon aec-amazon-adv aec-data aec-ai 2>/dev/null | tr "\n" " "; echo; echo -n "  releases: "; ls -t /opt/aec/releases 2>/dev/null | head -3 | tr "\n" " "; echo; echo -n "  incoming: "; ls /opt/aec/incoming 2>/dev/null | wc -l' 2>&1
  echo "  [提示] 回滚点：服务器 /opt/aec/releases/<上一版本> + /opt/aec/backups/pre-deploy-*（切换前完整快照）"
}

stage_accept() {
  log "=== accept: 服务器端验收 ==="
  load_ssh
  local flag=""; [ "${CHECK_FULL:-0}" = "1" ] && flag="--full"
  local out; out="$(ssh_exec "sudo -n bash /opt/aec/current/deploy/aec-p0/acceptance.sh $flag" 2>&1)"
  echo "$out"
  local fails; fails="$(echo "$out" | grep -c '^RESULT|.*|FAIL|')"
  local pass; pass="$(echo "$out" | grep -c '^RESULT|.*|PASS|')"
  log "  验收汇总: PASS=$pass FAIL=$fails"
  [ "$fails" -eq 0 ] || fail "验收存在 FAIL 项（$fails），请排查"
  log "  [OK] 验收全部通过"
}

# ---- 调度 ----
case "$STAGE" in
  onboard)   stage_onboard ;;
  preflight) stage_preflight ;;
  sync)      stage_sync ;;
  build)     stage_build ;;
  push)      stage_push ;;
  transfer)  stage_transfer ;;
  deploy)    stage_deploy ;;
  accept)    stage_accept ;;
  clean)     stage_clean ;;
  config-backup) stage_config_backup ;;
  rollback)  stage_rollback ;;
  status)    stage_status ;;
  all)
    stage_sync
    stage_config_backup
    stage_build
    stage_push
    stage_transfer
    stage_deploy
    if [ "$APPLY" -eq 1 ]; then stage_accept; else log "[DRY-RUN] all 完成（未 push/未切换/未验收；加 --apply 真正执行）"; fi
    ;;
esac
log "=== 完成: stage=$STAGE apply=$APPLY ==="
