#!/usr/bin/env bash
# 凭据统一来自 /opt/aec/config/db.env（600, root:root）；禁止在脚本内提供默认口令
[ -f /opt/aec/config/db.env ] || { echo "[FATAL] 缺少 /opt/aec/config/db.env，无法读取数据库/Redis 口令" >&2; exit 1; }
set -a; . /opt/aec/config/db.env; set +a
: "${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD 未配置}"
: "${REDIS_PASSWORD:?REDIS_PASSWORD 未配置}"
# 幂等数据库迁移执行器
# 用法: migrate.sh <mysql容器名> <库名> <迁移目录>
#   migrate.sh wm-p0-mysql db_admin deploy/aec-p0/mysql-init
# 规则:
#   1) 先确保 schema_migrations 表存在
#   2) 逐个 *.sql（按文件名排序）算 SHA256，与版本表比对
#   3) 已执行且 checksum 一致 -> SKIP（无变化不重复迁移）
#   4) 未执行 -> 先 mysqldump 备份该库，再执行，成功后记录版本+校验和
#   5) 已执行但 checksum 变化 -> 拒绝自动执行（防止不兼容变更），报错退出转人工
# 注意: 迁移失败不会自动回滚数据库（红线），保留备份与日志交人工处置。
set -euo pipefail

MYSQL_C="${1:-wm-p0-mysql}"
DB="${2:-db_admin}"
DIR="${3:-$(cd "$(dirname "$0")" && pwd)/mysql-init}"
MYSQL_PWD_ARG="-p${MYSQL_ROOT_PASSWORD}"

echo "[migrate] 目标容器=$MYSQL_C 库=$DB 目录=$DIR"

# 容器就绪检查（有限轮询，不盲等）
for i in $(seq 1 30); do
  docker exec "$MYSQL_C" mysql -uroot "$MYSQL_PWD_ARG" -e "SELECT 1" >/dev/null 2>&1 && break
  sleep 1
done

# 1) 确保版本表（按目标库建表；不依赖 00-schema-migrations.sql 的默认库上下文，
#    该文件已改为显式 db_admin 限定以适配 docker-entrypoint-initdb.d 空库初始化）
if ! docker exec -i "$MYSQL_C" mysql -uroot "$MYSQL_PWD_ARG" --default-character-set=utf8mb4 "$DB" <<'SQL' 2>/dev/null
CREATE TABLE IF NOT EXISTS schema_migrations (
  version     VARCHAR(64)  NOT NULL COMMENT '迁移版本号（通常为文件名）',
  checksum    VARCHAR(64)  NOT NULL COMMENT '迁移文件 SHA256 校验和',
  applied_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '执行时间',
  PRIMARY KEY (version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据库迁移版本记录';
SQL
then
  echo "[migrate] 建版本表失败" >&2; exit 1;
fi

BK_DIR="$(dirname "$0")/backups"
mkdir -p "$BK_DIR"
backed_up=0
backup_db() {
  if [ "$backed_up" -eq 0 ]; then
    echo "[migrate] 迁移前备份 $DB ..."
    docker exec "$MYSQL_C" mysqldump -uroot "$MYSQL_PWD_ARG" --single-transaction \
      --routines --triggers "$DB" > "$BK_DIR/${DB}-pre-migrate-$(date +%Y%m%d-%H%M%S).sql"
    backed_up=1
  fi
}

# 2-5) 逐个迁移文件
for f in "$DIR"/*.sql; do
  [ -f "$f" ] || continue
  name="$(basename "$f")"
  # 00 = 迁移表自身初始化；01 = 全量空库建库脚本（含 CREATE DATABASE 与所有表结构）。
  # 两者都只在首次建库时手动执行，不进入增量迁移的 checksum 校验：
  # 01-init.sql 会随 schema 演进被修正（如字段扩容），但生产库早已初始化，
  # 重放无意义且 checksum 漂移会误伤增量部署；对应变更均有 03-15 增量脚本覆盖。
  case "$name" in 00-schema-migrations.sql|01-init.sql) continue;; esac
  sum="$(sha256sum "$f" | awk '{print $1}')"
  existing="$(docker exec "$MYSQL_C" mysql -uroot "$MYSQL_PWD_ARG" -N \
    -e "SELECT checksum FROM $DB.schema_migrations WHERE version='$name'" 2>/dev/null || true)"
  if [ -n "$existing" ]; then
    if [ "$existing" = "$sum" ]; then
      echo "  SKIP $name（已执行，checksum 一致）"
    else
      echo "[migrate] 拒绝：$name 已执行但内容已变（checksum 不一致）。不兼容变更需人工处置。" >&2
      exit 1
    fi
    continue
  fi
  echo "  APPLY $name"
  backup_db
  if ! docker exec -i "$MYSQL_C" mysql -uroot "$MYSQL_PWD_ARG" --default-character-set=utf8mb4 "$DB" < "$f" 2>/dev/null; then
    echo "[migrate] 失败：$name。已保留备份 $BK_DIR/，不自动回滚数据库，转人工处置。" >&2
    exit 1
  fi
  docker exec "$MYSQL_C" mysql -uroot "$MYSQL_PWD_ARG" \
    -e "INSERT INTO $DB.schema_migrations(version,checksum) VALUES('$name','$sum')" 2>/dev/null
done
echo "[migrate] 完成：$DB"
