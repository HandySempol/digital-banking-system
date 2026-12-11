#!/bin/bash
set -e

# =====================================================================
# PC 1 - DISASTER RECOVERY: PER-SHARD PRIMARY FAILOVER + PROXYSQL REROUTE
# Usage:
#   ./scripts/failover.sh [shard_number: 1..5]   (default: 3)
# Target: Recovery Time Objective (RTO) < 15 seconds
# =====================================================================

SHARD="${1:-3}"
if [ "${SHARD}" -lt 1 ] || [ "${SHARD}" -gt 5 ]; then
    echo "Error: Shard number must be between 1 and 5."
    exit 1
fi

PRIMARY_CONTAINER="pc1-s${SHARD}-primary"
REPLICA_CONTAINER="pc1-s${SHARD}-replica"
WRITER_HG=$((SHARD * 10))
READER_HG=$((SHARD * 10 + 1))
MOD_VALUE=$((SHARD - 1))
ROOT_PASS="root_pass_2026"

# Preserve auto_increment_offset so user_id mod 5 remains exact after failover
if [ "${SHARD}" -eq 1 ]; then
    AI_OFFSET=5
else
    AI_OFFSET="${SHARD}"
fi

echo "============================================================"
echo "  PC 1 DISASTER RECOVERY - SHARD ${SHARD} (user_id mod 5 = ${MOD_VALUE})"
echo "  Primary: ${PRIMARY_CONTAINER} -> Candidate: ${REPLICA_CONTAINER}"
echo "  Target : RTO < 15 seconds"
echo "============================================================"

if ! docker ps --format '{{.Names}}' | grep -q "^${REPLICA_CONTAINER}$"; then
    echo "ERROR: ${REPLICA_CONTAINER} is not running!"
    exit 1
fi

READ_ONLY_STATE=$(docker exec "${REPLICA_CONTAINER}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT @@read_only;" 2>/dev/null || echo "error")
if [ "${READ_ONLY_STATE}" = "0" ] && ! docker ps --format '{{.Names}}' | grep -q "^${PRIMARY_CONTAINER}$"; then
    echo "WARNING: ${REPLICA_CONTAINER} is ALREADY promoted to Primary (read_only=0)."
    echo "Run ./scripts/reset-cluster.sh to reset the cluster before repeating failover test."
    exit 0
fi

START_TIME=$(date +%s)

echo "[1/4] Simulating Primary failure: stopping ${PRIMARY_CONTAINER}..."
docker stop "${PRIMARY_CONTAINER}" >/dev/null

echo "[2/4] Promoting ${REPLICA_CONTAINER} to Read/Write Primary (preserving mod-5 auto_increment)..."
docker exec -i "${REPLICA_CONTAINER}" mysql -uroot -p"${ROOT_PASS}" <<EOSQL
STOP REPLICA;
RESET REPLICA ALL;
SET PERSIST super_read_only = OFF;
SET PERSIST read_only = OFF;
SET PERSIST auto_increment_increment = 5;
SET PERSIST auto_increment_offset = ${AI_OFFSET};
EOSQL

echo "[3/4] Updating pc1-proxysql hostgroups (Writer HG ${WRITER_HG} & Reader HG ${READER_HG})..."
docker exec -i pc1-proxysql mysql -h 127.0.0.1 -P 6032 -uradmin -pradmin <<EOSQL
DELETE FROM mysql_servers WHERE hostgroup_id IN (${WRITER_HG}, ${READER_HG}) AND hostname='${PRIMARY_CONTAINER}';
REPLACE INTO mysql_servers (hostgroup_id, hostname, port, weight, max_connections)
VALUES (${WRITER_HG}, '${REPLICA_CONTAINER}', 3306, 1000, 50);
REPLACE INTO mysql_servers (hostgroup_id, hostname, port, weight, max_connections)
VALUES (${READER_HG}, '${REPLICA_CONTAINER}', 3306, 1000, 50);
LOAD MYSQL SERVERS TO RUNTIME;
SAVE MYSQL SERVERS TO DISK;
EOSQL

echo "[4/4] Verifying write routing on Shard ${SHARD} via pc1-proxysql..."
EXPECTED_HOST=$(docker inspect --format '{{.Config.Hostname}}' "${REPLICA_CONTAINER}" | xargs)
VERIFY_OUT=$(docker exec pc1-proxysql mysql -c -h 127.0.0.1 -P 6033 -ubanking_user -pbanking_pass -N -e \
    "/* shard=${MOD_VALUE},rw=w */ SELECT CONCAT(@@hostname, ':read_only=', @@read_only);" 2>/dev/null)

if [ "${VERIFY_OUT}" != "${EXPECTED_HOST}:read_only=0" ]; then
    echo "ERROR: Expected ${EXPECTED_HOST}:read_only=0, got '${VERIFY_OUT}'!"
    exit 1
fi

END_TIME=$(date +%s)
RTO=$((END_TIME - START_TIME))

echo "------------------------------------------------------------"
echo "  Verified Target via ProxySQL : ${VERIFY_OUT}"
echo "  Recovery Time Objective (RTO): ${RTO} detik"
if [ "${RTO}" -lt 15 ]; then
    echo "  Status Target RTO < 15 detik : TERCAPAI (BERHASIL)"
else
    echo "  Status Target RTO < 15 detik : TERLAMPAUI"
fi
echo "  Note: Shards lainnya tetap berjalan normal tanpa gangguan."
echo "------------------------------------------------------------"
