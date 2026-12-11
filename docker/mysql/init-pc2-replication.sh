#!/bin/bash
set -e

echo "============================================================"
echo "  PC 2 (BACKUP SERVER) - INITIALIZING 5-SHARD REPLICATION   "
echo "============================================================"

ROOT_PASS="root_pass_2026"
REPL_USER="repl_user"
REPL_PASS="repl_pass_2026"
PC1_IP="${PC1_IP:-}"

for SHARD in 1 2 3 4 5; do
    PC2_PRIMARY="pc2-s${SHARD}-primary"
    PC2_REPLICA="pc2-s${SHARD}-replica"
    PC1_PORT=$((3310 + SHARD))

    echo "[Shard ${SHARD}] Waiting for ${PC2_PRIMARY} and ${PC2_REPLICA}..."
    until mysqladmin ping -h "${PC2_PRIMARY}" -uroot -p"${ROOT_PASS}" --silent 2>/dev/null; do
        sleep 2
    done
    until mysqladmin ping -h "${PC2_REPLICA}" -uroot -p"${ROOT_PASS}" --silent 2>/dev/null; do
        sleep 2
    done

    # Ensure GTID_MODE=ON & memory tuning even on Windows Docker Desktop (where bind-mounted .cnf is 0777-ignored)
    for NODE in "${PC2_PRIMARY}" "${PC2_REPLICA}"; do
        CUR_GTID=$(mysql -h "${NODE}" -uroot -p"${ROOT_PASS}" -N -e "SELECT @@GLOBAL.gtid_mode;" 2>/dev/null || echo "OFF")
        if [ "${CUR_GTID}" != "ON" ]; then
            echo "[Shard ${SHARD}] Enabling GTID_MODE=ON online on ${NODE}..."
            mysql -h "${NODE}" -uroot -p"${ROOT_PASS}" <<EOSQL
STOP REPLICA;
RESET REPLICA ALL;
SET PERSIST innodb_buffer_pool_size = 50331648;
SET PERSIST max_connections = 64;
SET PERSIST time_zone = '+07:00';
SET PERSIST enforce_gtid_consistency = ON;
SET PERSIST gtid_mode = OFF_PERMISSIVE;
SET PERSIST gtid_mode = ON_PERMISSIVE;
SET PERSIST gtid_mode = ON;
RESET MASTER;
EOSQL
        fi
    done

    # 1. Inter-PC Realtime Replication: PC 1 Primary (port 3311..3315) -> PC 2 Standby Primary
    if [ -n "${PC1_IP}" ] && [ "${PC1_IP}" != "CHANGE_ME" ]; then
        IO_P=$(mysql -h "${PC2_PRIMARY}" -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_IO_Running:/ {print $2}' || true)
        SQL_P=$(mysql -h "${PC2_PRIMARY}" -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_SQL_Running:/ {print $2}' || true)

        if [ "${IO_P}" = "Yes" ] && [ "${SQL_P}" = "Yes" ]; then
            echo "[Shard ${SHARD}] Inter-PC replication ${PC1_IP}:${PC1_PORT} -> ${PC2_PRIMARY} already active."
        else
            echo "[Shard ${SHARD}] Connecting Inter-PC replication ${PC1_IP}:${PC1_PORT} -> ${PC2_PRIMARY}..."
            mysql -h "${PC2_PRIMARY}" -uroot -p"${ROOT_PASS}" <<EOSQL
STOP REPLICA;
RESET REPLICA ALL;
CHANGE REPLICATION SOURCE TO
    SOURCE_HOST='${PC1_IP}',
    SOURCE_PORT=${PC1_PORT},
    SOURCE_USER='${REPL_USER}',
    SOURCE_PASSWORD='${REPL_PASS}',
    SOURCE_AUTO_POSITION=1,
    GET_SOURCE_PUBLIC_KEY=1;
START REPLICA;
SET PERSIST read_only = ON;
SET PERSIST super_read_only = ON;
EOSQL
            echo "[Shard ${SHARD}] PC 2 Primary is now Standby (read-only) replicating from PC 1."
        fi
    else
        echo "[Shard ${SHARD}] WARNING: PC1_IP not set. Setting ${PC2_PRIMARY} to Standby (read-only)."
        mysql -h "${PC2_PRIMARY}" -uroot -p"${ROOT_PASS}" -e "SET PERSIST read_only = ON; SET PERSIST super_read_only = ON;"
    fi

    # 2. Intra-PC Replication: PC 2 Standby Primary -> PC 2 Replica
    IO_R=$(mysql -h "${PC2_REPLICA}" -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_IO_Running:/ {print $2}' || true)
    SQL_R=$(mysql -h "${PC2_REPLICA}" -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_SQL_Running:/ {print $2}' || true)

    if [ "${IO_R}" = "Yes" ] && [ "${SQL_R}" = "Yes" ]; then
        echo "[Shard ${SHARD}] Local replication ${PC2_PRIMARY} -> ${PC2_REPLICA} already active."
    else
        echo "[Shard ${SHARD}] Configuring local replication ${PC2_PRIMARY} -> ${PC2_REPLICA}..."
        mysql -h "${PC2_REPLICA}" -uroot -p"${ROOT_PASS}" <<EOSQL
STOP REPLICA;
RESET REPLICA ALL;
CHANGE REPLICATION SOURCE TO
    SOURCE_HOST='${PC2_PRIMARY}',
    SOURCE_PORT=3306,
    SOURCE_USER='${REPL_USER}',
    SOURCE_PASSWORD='${REPL_PASS}',
    SOURCE_AUTO_POSITION=1,
    GET_SOURCE_PUBLIC_KEY=1;
START REPLICA;
SET PERSIST read_only = ON;
SET PERSIST super_read_only = ON;
EOSQL
        echo "[Shard ${SHARD}] Local PC 2 Replica started."
    fi
done

echo "[ProxySQL] Waiting for pc2-proxysql admin interface..."
until mysql -h pc2-proxysql -P 6032 -uradmin -pradmin -e "SELECT 1;" >/dev/null 2>&1; do
    sleep 2
done

mysql -h pc2-proxysql -P 6032 -uradmin -pradmin <<EOSQL
LOAD MYSQL USERS TO RUNTIME;
LOAD MYSQL SERVERS TO RUNTIME;
LOAD MYSQL QUERY RULES TO RUNTIME;
SAVE MYSQL USERS TO DISK;
SAVE MYSQL SERVERS TO DISK;
SAVE MYSQL QUERY RULES TO DISK;
EOSQL

echo "============================================================"
echo "  PC 2 - ALL 5 SHARDS & PROXYSQL STANDBY READY              "
echo "============================================================"
