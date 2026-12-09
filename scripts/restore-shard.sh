#!/bin/bash
set -e

# =====================================================================
# PC 1 - RESTORE SHARD FROM EXTERNAL SSD BACKUP
# Usage:
#   ./scripts/restore-shard.sh <1..5> [path/to/backup-sN.sql]
# =====================================================================

SHARD="${1}"
if [ -z "${SHARD}" ] || [ "${SHARD}" -lt 1 ] || [ "${SHARD}" -gt 5 ]; then
    echo "Usage: $0 <shard_number: 1..5> [backup_sql_file]"
    exit 1
fi

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DEFAULT_DIR="${EXTERNAL_SSD_PATH:-${PROJECT_DIR}/backups/ssd-eksternal}"
SQL_FILE="${2:-${DEFAULT_DIR}/backup-s${SHARD}.sql}"
ROOT_PASS="root_pass_2026"

if [ ! -f "${SQL_FILE}" ]; then
    echo "Error: Backup file not found: ${SQL_FILE}"
    exit 1
fi

TARGET_CONTAINER="pc1-s${SHARD}-primary"
if ! docker ps --format '{{.Names}}' | grep -q "^${TARGET_CONTAINER}$"; then
    TARGET_CONTAINER="pc1-s${SHARD}-replica"
fi

echo "============================================================"
echo "  RESTORING SHARD ${SHARD} INTO ${TARGET_CONTAINER}"
echo "  Source File: ${SQL_FILE}"
echo "============================================================"

docker exec -i "${TARGET_CONTAINER}" mysql -uroot -p"${ROOT_PASS}" < "${SQL_FILE}"

echo "=== Restore completed successfully on ${TARGET_CONTAINER} ==="
