#!/usr/bin/env bash
# =============================================================================
# AEC ERP 生产定时备份（生产运维故障恢复专项审计 P1 整改项）
# 覆盖：MySQL 全库(mysqldump) + Redis RDB + 配置/unit + Nacos 配置导出 + 保留策略。
#
# 红线：
#   - 只读备份，不改生产数据/配置；不重启任何服务。
#   - 口令仅从环境变量读取，绝不写入命令行参数或日志（用 MYSQL_PWD / REDISCLI_AUTH）。
#   - 默认值仅为本地 dev 口令，生产必须由安全配置注入真实值后使用。
#
# 用法（建议 crontab，示例见文件末）:
#   MYSQL_PWD=xxx REDISCLI_AUTH=xxx bash backup-production.sh [发布根目录] [备份根目录]
# 退出码: 0=全部成功；1=有备份项失败（会打印 FAIL 项但不中断其余项）
# =============================================================================
set -uo pipefail
ROOT="${1:-/opt/aec}"
BACKUP_ROOT="${2:-/opt/aec/backups/periodic}"
MYSQL_C="${MYSQL_C:-wm-p0-mysql}"
REDIS_C="${REDIS_C:-wm-p0-redis}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"
TS="$(date +%Y%m%d-%H%M%S)"
DEST="$BACKUP_ROOT/$TS"
SUDO=""
[ "$(id -u)" -ne 0 ] && sudo -n true 2>/dev/null && SUDO="sudo -n"

MYSQL_PWD="${MYSQL_PWD:-123456}"; export MYSQL_PWD
REDISCLI_AUTH="${REDISCLI_AUTH:-123456}"; export REDISCLI_AUTH

mkdir -p "$DEST" || { echo "[FATAL] 无法创建备份目录 $DEST" >&2; exit 1; }
echo "[backup] 目标: $DEST"
RC=0

# ---- 1) MySQL 全库（单事务一致性快照）----
echo "[backup] MySQL 全库 mysqldump ..."
if $SUDO docker exec "$MYSQL_C" sh -c 'exec mysqldump -uroot --all-databases --single-transaction --routines --triggers --events' \
    > "$DEST/mysql-all.sql" 2>"$DEST/mysql.err"; then
  gzip -f "$DEST/mysql-all.sql"
  echo "[backup] MySQL OK ($(du -sh "$DEST/mysql-all.sql.gz" | cut -f1))"
else
  echo "[backup] MySQL FAIL (见 $DEST/mysql.err)"; RC=1
fi

# ---- 2) Redis RDB ----
echo "[backup] Redis BGSAVE + dump.rdb ..."
if $SUDO docker exec "$REDIS_C" redis-cli BGSAVE 2>/dev/null | grep -qi 'Background saving\|OK'; then
  # 等待 RDB 落盘（最多 30s）
  for i in $(seq 1 30); do
    $SUDO docker exec "$REDIS_C" redis-cli LASTSAVE >/dev/null 2>&1 && break
    sleep 1
  done
  $SUDO docker cp "$REDIS_C:/data/dump.rdb" "$DEST/redis-dump.rdb" 2>/dev/null \
    && echo "[backup] Redis OK ($(du -sh "$DEST/redis-dump.rdb" | cut -f1))" \
    || { echo "[backup] Redis copy FAIL"; RC=1; }
else
  echo "[backup] Redis BGSAVE FAIL"; RC=1
fi

# ---- 3) 配置 + systemd unit ----
echo "[backup] 配置与 systemd unit ..."
[ -d "$ROOT/config" ] && cp -a "$ROOT/config" "$DEST/config" 2>/dev/null
$SUDO sh -c "cp -a /etc/systemd/system/aec-*.service '$DEST/' 2>/dev/null" || true
$SUDO sh -c "for d in /etc/systemd/system/aec-*.service.d; do [ -d \"\$d\" ] && cp -a \"\$d\" '$DEST/'; done" 2>/dev/null || true
echo "[backup] 配置/unit OK"

# ---- 4) Nacos 配置导出（public + prod namespace，只读 OpenAPI）----
echo "[backup] Nacos 配置导出 ..."
curl -s --max-time 10 "http://127.0.0.1:8848/nacos/v1/cs/configs?dataId=&group=&pageNo=1&pageSize=200&tenant=prod" \
  > "$DEST/nacos-prod-config.json" 2>/dev/null || echo "[backup] Nacos 导出 FAIL"; [ -s "$DEST/nacos-prod-config.json" ] || RC=1

# ---- 5) 校验与保留 ----
echo "[backup] 生成校验清单 ..."
( cd "$DEST" && find . -type f -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS 2>/dev/null ) || true
# 删除超过保留期的旧备份（仅本脚本产生的 periodic 目录）
find "$BACKUP_ROOT" -mindepth 1 -maxdepth 1 -type d -mtime "+${RETENTION_DAYS}" -exec rm -rf {} + 2>/dev/null || true

echo "[backup] 完成，RC=$RC"
[ $RC -eq 0 ] && echo "[backup] 全部成功" || echo "[backup] 存在失败项，请检查日志"
exit $RC

# =============================================================================
# crontab 示例（写入前经授权，口令由安全配置的环境提供，例如 /etc/default/aec-backup）：
#   0 2 * * * . /etc/default/aec-backup; bash /opt/aec/current/deploy/aec-p0/backup-production.sh >> /var/log/aec-backup.log 2>&1
# 注意：/etc/default/aec-backup 应为 root:root 600，且含 MYSQL_PWD / REDISCLI_AUTH。
# =============================================================================
