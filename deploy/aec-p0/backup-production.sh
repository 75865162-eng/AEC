#!/usr/bin/env bash
# AEC 生产每日备份（root cron）：MySQL 全库 + Redis RDB + 配置 + Nacos 配置，保留 14 天
set -uo pipefail
DEST_ROOT=/opt/aec/backups/periodic
TS=$(date +%Y%m%d-%H%M%S)
DEST="$DEST_ROOT/$TS"
mkdir -p "$DEST" || exit 1
[ -f /etc/default/aec-backup ] && . /etc/default/aec-backup
RC=0

# 1) MySQL 全库
if docker exec -e MYSQL_PWD="${MYSQL_PWD:?}" wm-p0-mysql sh -c 'exec mysqldump -uroot --all-databases --single-transaction --routines --triggers --events' 2>"$DEST/mysql.err" | gzip > "$DEST/mysql-all.sql.gz"; then
  echo "[backup] mysql ok $(du -sh "$DEST/mysql-all.sql.gz" | cut -f1)"
else
  echo "[backup] mysql FAIL"; RC=1
fi

# 1b) Quartz 执行记录保留 30 天
docker exec -e MYSQL_PWD="${MYSQL_PWD:?}" wm-p0-mysql mysql -uroot -N -e "DELETE FROM db_admin.t_sys_quartz_task_log WHERE start_time < DATE_SUB(NOW(), INTERVAL 30 DAY);" 2>/dev/null || true

# 2) Redis RDB
if docker exec -e REDISCLI_AUTH="${REDISCLI_AUTH:?}" wm-p0-redis redis-cli BGSAVE 2>/dev/null | grep -qi 'Background saving\|OK' || true; then
  for i in $(seq 1 30); do
    LAST=$(docker exec -e REDISCLI_AUTH="$REDISCLI_AUTH" wm-p0-redis redis-cli LASTSAVE 2>/dev/null | tr -d '\r')
    sleep 1
    [ -n "$LAST" ] && [ "$LAST" != "0" ] && break
  done
  docker cp wm-p0-redis:/data/dump.rdb "$DEST/redis-dump.rdb" 2>/dev/null && echo "[backup] redis ok" || { echo "[backup] redis FAIL"; RC=1; }
fi

# 3) 配置与 systemd unit
cp -a /opt/aec/config "$DEST/config" 2>/dev/null
cp -a /etc/systemd/system/aec-*.service "$DEST/" 2>/dev/null

# 4) Nacos 配置导出（带鉴权）
NACOS_TOKEN=$(curl -s -m 10 -X POST "http://127.0.0.1:8848/nacos/v1/auth/login" \
  -d "username=${NACOS_ADMIN_USER:-nacos}&password=${NACOS_ADMIN_PASS:-}" \
  | python3 -c 'import sys,json;print(json.load(sys.stdin).get("accessToken",""))' 2>/dev/null)
for ns in prod ""; do
  name=$([ -z "$ns" ] && echo public || echo "$ns")
  curl -s -m 15 "http://127.0.0.1:8848/nacos/v1/cs/configs?search=accurate&dataId=&group=&pageNo=1&pageSize=200&tenant=${ns}&accessToken=${NACOS_TOKEN}" \
    > "$DEST/nacos-${name}-config.json" 2>/dev/null
  [ -s "$DEST/nacos-${name}-config.json" ] || { echo "[backup] nacos $name FAIL"; RC=1; }
done

# 5) 校验与保留
( cd "$DEST" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS ) 2>/dev/null
find "$DEST_ROOT" -mindepth 1 -maxdepth 1 -type d -mtime +14 -exec rm -rf {} + 2>/dev/null
echo "[backup] done rc=$RC dest=$DEST"
exit $RC
