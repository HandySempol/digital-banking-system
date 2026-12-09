#!/bin/bash
set -e

# =====================================================================
# PC 1 - SHARD BACKUP TO EXTERNAL SSD (backup-s1.sql .. backup-s5.sql)
# Usage:
#   ./scripts/backup-shards.sh [target_directory]
#   Example for macOS External SSD:
#     ./scripts/backup-shards.sh "/Volumes/AMA_SSD/digital-banking-backups"
# =====================================================================

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
BACKUP_DIR="${1:-${EXTERNAL_SSD_PATH:-${PROJECT_DIR}/backups/ssd-eksternal}}"
ROOT_PASS="root_pass_2026"

mkdir -p "${BACKUP_DIR}"

echo "============================================================"
echo "  PC 1 - BACKUP COPY 5 SHARDS (SSD EKSTERNAL)               "
echo "  Target Directory: ${BACKUP_DIR}"
echo "============================================================"

for SHARD in 1 2 3 4 5; do
    REPLICA_CONTAINER="pc1-s${SHARD}-replica"
    PRIMARY_CONTAINER="pc1-s${SHARD}-primary"
    OUT_FILE="${BACKUP_DIR}/backup-s${SHARD}.sql"

    if docker ps --format '{{.Names}}' | grep -q "^${REPLICA_CONTAINER}$"; then
        SOURCE_CONTAINER="${REPLICA_CONTAINER}"
    elif docker ps --format '{{.Names}}' | grep -q "^${PRIMARY_CONTAINER}$"; then
        SOURCE_CONTAINER="${PRIMARY_CONTAINER}"
    else
        echo "[Shard ${SHARD}] ERROR: Neither ${REPLICA_CONTAINER} nor ${PRIMARY_CONTAINER} is running!"
        exit 1
    fi

    echo "[Shard ${SHARD}] Dumping from ${SOURCE_CONTAINER} -> backup-s${SHARD}.sql ..."
    docker exec "${SOURCE_CONTAINER}" mysqldump \
        -uroot -p"${ROOT_PASS}" \
        --single-transaction \
        --routines \
        --triggers \
        --set-gtid-purged=OFF \
        --databases digitalbank > "${OUT_FILE}"

    SIZE=$(du -h "${OUT_FILE}" | awk '{print $1}')
    echo "[Shard ${SHARD}] Saved ${OUT_FILE} (${SIZE})"
done

echo "============================================================"
echo "  ALL 5 SHARD BACKUPS COMPLETED SUCCESSFULLY                "
ls -lh "${BACKUP_DIR}"/backup-s*.sql
echo "============================================================"
