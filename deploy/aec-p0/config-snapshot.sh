#!/usr/bin/env bash
# =============================================================================
# 生产端：配置版本化快照（与服务端当前发布版本绑定）
# =============================================================================
# 用法: sudo bash config-snapshot.sh [keep_count]
# 产物: /opt/aec/config-snapshots/<release-sha>-<ts>/
#   - config/            /opt/aec/config 全量（含敏感值，目录 700）
#   - certs-live/        TLS 证书稳定副本
#   - nginx.conf         当前版本 nginx 配置
#   - aec-*.service      当前 systemd unit
#   - nacos-prod.json / nacos-public.json  Nacos 配置导出（带鉴权）
#   - manifest.json      脱敏清单（文件名 + sha256 + Nacos dataId，不含明文）
#   - SHA256SUMS         快照内所有文件校验和
# 末尾输出 MANIFEST_BEGIN/END 包裹的 manifest.json，供云端留档（不含敏感值）。
# 仅保留最近 N 份（默认 10）。
# =============================================================================
set -uo pipefail

ROOT="${ROOT_DIR:-/opt/aec}"
SNAP_ROOT="$ROOT/config-snapshots"
KEEP="${1:-10}"

log() { echo "[$(date '+%H:%M:%S')] $*" >&2; }
[ "$(id -u)" -eq 0 ] || { echo "[FATAL] 需 root 运行（读取 /opt/aec/config）" >&2; exit 1; }

CUR_SHA="$(basename "$(readlink -f "$ROOT/current" 2>/dev/null || echo unknown)")"
TS="$(date '+%Y%m%d-%H%M%S')"
DEST="$SNAP_ROOT/${CUR_SHA}-${TS}"

mkdir -p "$DEST" || exit 1
chmod 700 "$SNAP_ROOT" "$DEST"

# 1) 配置与运行单元（含敏感值，仅服务器本地保留）
cp -a "$ROOT/config" "$DEST/config" 2>/dev/null || log "警告：config 目录复制失败"
[ -d "$ROOT/certs-live" ] && cp -a "$ROOT/certs-live" "$DEST/certs-live" 2>/dev/null || true
cp -a "$ROOT/current/deploy/aec-p0/nginx.conf" "$DEST/nginx.conf" 2>/dev/null || true
cp -a /etc/systemd/system/aec-*.service "$DEST/" 2>/dev/null || true
for u in /etc/systemd/system/aec-*.service.d; do
  [ -d "$u" ] && cp -a "$u" "$DEST/" 2>/dev/null || true
done

# 2) Nacos 配置导出（凭据来自 /etc/default/aec-backup 或 /opt/aec/config/db.env）
NACOS_OK=0
if [ -f /etc/default/aec-backup ]; then
  set -a; . /etc/default/aec-backup 2>/dev/null || true; set +a
fi
if [ -z "${NACOS_ADMIN_PASS:-}" ] && [ -f "$ROOT/config/nacos-admin-cred.txt" ]; then
  NACOS_ADMIN_USER="$(cut -d: -f1 "$ROOT/config/nacos-admin-cred.txt" 2>/dev/null || echo nacos)"
  NACOS_ADMIN_PASS="$(cut -d: -f2- "$ROOT/config/nacos-admin-cred.txt" 2>/dev/null || true)"
fi
NACOS_TOKEN="$(curl -s -m 10 -X POST "http://127.0.0.1:8848/nacos/v1/auth/login" \
  -d "username=${NACOS_ADMIN_USER:-nacos}&password=${NACOS_ADMIN_PASS:-}" 2>/dev/null \
  | python3.11 -c 'import sys,json;print(json.load(sys.stdin).get("accessToken",""))' 2>/dev/null || echo '')"
for ns in prod ""; do
  name=$([ -z "$ns" ] && echo public || echo "$ns")
  curl -s -m 20 "http://127.0.0.1:8848/nacos/v1/cs/configs?search=accurate&dataId=&group=&pageNo=1&pageSize=500&tenant=${ns}&accessToken=${NACOS_TOKEN}" \
    -o "$DEST/nacos-${name}.json" 2>/dev/null || true
  if [ -s "$DEST/nacos-${name}.json" ] && python3.11 -c "import json,sys; json.load(open('$DEST/nacos-${name}.json'))" 2>/dev/null; then
    NACOS_OK=1
  else
    log "警告：Nacos $name 导出无效"
    rm -f "$DEST/nacos-${name}.json"
  fi
done

# 3) 脱敏 manifest（只放文件名/哈希/dataId，不含任何配置值）
python3.11 - "$DEST" "$CUR_SHA" "$TS" <<'PY'
import hashlib, json, os, sys
dest, sha, ts = sys.argv[1], sys.argv[2], sys.argv[3]
files = []
for base, dirs, names in os.walk(dest):
    dirs.sort(); names.sort()
    for n in names:
        p = os.path.join(base, n)
        rel = os.path.relpath(p, dest)
        if rel in ('manifest.json', 'SHA256SUMS'):
            continue
        h = hashlib.sha256()
        with open(p, 'rb') as f:
            for chunk in iter(lambda: f.read(1 << 20), b''):
                h.update(chunk)
        files.append({'path': rel, 'size': os.path.getsize(p), 'sha256': h.hexdigest()})
nacos = {}
for name in ('prod', 'public'):
    p = os.path.join(dest, f'nacos-{name}.json')
    if not os.path.exists(p):
        nacos[name] = {'present': False}
        continue
    try:
        data = json.load(open(p))
        items = data.get('pageItems') or data.get('configs') or []
        ids = sorted(f"{i.get('group','')}/{i.get('dataId','')}" for i in items)
        nacos[name] = {'present': True, 'count': len(ids), 'data_ids': ids}
    except Exception as e:
        nacos[name] = {'present': False, 'error': str(e)}
m = {'release': sha, 'generated_at': ts, 'snapshot_dir': dest,
     'file_count': len(files), 'files': files, 'nacos': nacos}
open(os.path.join(dest, 'manifest.json'), 'w').write(json.dumps(m, ensure_ascii=False, indent=2) + '\n')
PY

# 4) 校验和
( cd "$DEST" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS ) 2>/dev/null || true

# 5) 保留最近 N 份
ls -1dt "$SNAP_ROOT"/* 2>/dev/null | tail -n +$((KEEP + 1)) | while IFS= read -r old; do
  rm -rf "$old"
done

log "快照完成: $DEST ($(du -sh "$DEST" 2>/dev/null | cut -f1))"
echo "SNAPSHOT_DIR=$DEST"
echo "MANIFEST_BEGIN"
cat "$DEST/manifest.json"
echo "MANIFEST_END"
