#!/bin/bash
set -e

echo "============================================================"
echo "    DISASTER RECOVERY - FAILOVER SIMULATION                 "
echo "    Target: RTO < 15 seconds                               "
echo "============================================================"

# Cek apakah Replica 1 masih berstatus Standby
CURRENT_STATUS=$(docker exec digital-banking-db-replica-1 psql -U postgres -d digitalbank -t -c "SELECT pg_is_in_recovery();" 2>/dev/null | xargs || echo "error")

if [ "$CURRENT_STATUS" = "f" ]; then
    echo " PERINGATAN: Replica 1 SUDAH BERSTATUS PRIMARY (sudah dipromosikan sebelumnya)!"
    echo " Untuk melakukan pengujian failover ulang dari awal, silakan jalankan:"
    echo "    ./scripts/reset-cluster.sh"
    echo "============================================================"
    exit 0
fi

START_TIME=$(date +%s)

echo "[1/4] Simulating failure: Stopping PostgreSQL Primary..."
docker stop digital-banking-db-primary

echo "[2/4] Triggering pg_promote() on PostgreSQL Replica 1..."
docker exec digital-banking-db-replica-1 psql -U postgres -d digitalbank -c "SELECT pg_promote();"

echo "[3/4] Verifying Replica 1 status..."
IS_STANDBY=$(docker exec digital-banking-db-replica-1 psql -U postgres -d digitalbank -t -c "SELECT pg_is_in_recovery();" | xargs)

END_TIME=$(date +%s)
RTO=$((END_TIME - START_TIME))

echo "[4/4] Evaluation:"
if [ "$IS_STANDBY" = "f" ]; then
    echo "------------------------------------------------------------"
    echo " SUCCESS: PostgreSQL Replica 1 has been PROMOTED to PRIMARY!"
    echo " Node status: Read/Write active"
    echo " Recovery Time Objective (RTO): ${RTO} detik"
    if [ $RTO -lt 15 ]; then
        echo " Target RTO < 15 detik: TERCAPAI (MEMENUHI SYARAT LAPORAN)"
    else
        echo " Target RTO < 15 detik: Terlampaui"
    fi
    echo "------------------------------------------------------------"
else
    echo " FAILED: Replica 1 masih berstatus standby."
    exit 1
fi
