#!/bin/bash
set -e

# =====================================================================
# PC 2 - DISASTER RECOVERY TAKEOVER (PC 1 FAILURE -> PROMOTE PC 2)
# Usage:
#   ./scripts/pc2-failover-takeover.sh
# Target: Recovery Time Objective (RTO) < 15 seconds
# =====================================================================

ROOT_PASS="root_pass_2026"

echo "============================================================"
echo "  PC 2 DISASTER RECOVERY - TAKEOVER FROM PC 1               "
echo "  Promoting all 5 Standby Shards to Active Read/Write       "
echo "  Target: RTO < 15 seconds                                  "
echo "============================================================"

START_TIME=$(date +%s)

for SHARD in 1 2 3 4 5; do
    P_NAME="pc2-s${SHARD}-primary"
    if [ "${SHARD}" -eq 1 ]; then
        AI_OFFSET=5
    else
        AI_OFFSET="${SHARD}"
    fi

    echo "[Shard ${SHARD}] Promoting ${P_NAME} (read_only=OFF, auto_increment_offset=${AI_OFFSET})..."
    docker exec -i "${P_NAME}" mysql -uroot -p"${ROOT_PASS}" <<EOSQL
STOP REPLICA;
RESET REPLICA ALL;
SET PERSIST super_read_only = OFF;
SET PERSIST read_only = OFF;
SET PERSIST auto_increment_increment = 5;
SET PERSIST auto_increment_offset = ${AI_OFFSET};
EOSQL
done

echo "[ProxySQL] Reloading pc2-proxysql runtime..."
docker exec pc2-proxysql mysql -h 127.0.0.1 -P 6032 -uradmin -pradmin -e "LOAD MYSQL SERVERS TO RUNTIME;" >/dev/null

END_TIME=$(date +%s)
RTO=$((END_TIME - START_TIME))

echo "------------------------------------------------------------"
echo "  PC 2 TAKEOVER COMPLETED!"
echo "  All 5 Shards on PC 2 are now ACTIVE Read/Write Primaries."
echo "  Recovery Time Objective (RTO): ${RTO} detik"
if [ "${RTO}" -lt 15 ]; then
    echo "  Status Target RTO < 15 detik : TERCAPAI (BERHASIL)"
else
    echo "  Status Target RTO < 15 detik : TERLAMPAUI"
fi
echo "  Clients can now access PC 2 at https://<IP_PC2>"
echo "------------------------------------------------------------"
