#!/bin/bash
set -e

echo "============================================================"
echo "  PC 1 - INITIALIZING 5-SHARD MYSQL BINLOG REPLICATION      "
echo "============================================================"

ROOT_PASS="root_pass_2026"
REPL_USER="repl_user"
REPL_PASS="repl_pass_2026"

for SHARD in 1 2 3 4 5; do
    PRIMARY_HOST="pc1-s${SHARD}-primary"
    REPLICA_HOST="pc1-s${SHARD}-replica"

    echo "[Shard ${SHARD}] Waiting for ${PRIMARY_HOST} and ${REPLICA_HOST}..."
    until mysqladmin ping -h "${PRIMARY_HOST}" -uroot -p"${ROOT_PASS}" --silent 2>/dev/null; do
        sleep 2
    done
    until mysqladmin ping -h "${REPLICA_HOST}" -uroot -p"${ROOT_PASS}" --silent 2>/dev/null; do
        sleep 2
    done

    # Ensure users & schema exist on Primary (idempotent safety)
    mysql -h "${PRIMARY_HOST}" -uroot -p"${ROOT_PASS}" <<EOSQL
SET GLOBAL super_read_only = OFF;
SET GLOBAL read_only = OFF;
CREATE USER IF NOT EXISTS '${REPL_USER}'@'%' IDENTIFIED WITH mysql_native_password BY '${REPL_PASS}';
GRANT REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO '${REPL_USER}'@'%';
CREATE USER IF NOT EXISTS 'monitor'@'%' IDENTIFIED WITH mysql_native_password BY 'monitor_pass';
GRANT USAGE, REPLICATION CLIENT ON *.* TO 'monitor'@'%';
CREATE USER IF NOT EXISTS 'banking_user'@'%' IDENTIFIED WITH mysql_native_password BY 'banking_pass';
GRANT ALL PRIVILEGES ON digitalbank.* TO 'banking_user'@'%';
FLUSH PRIVILEGES;
EOSQL

    # Check if Replica is already replicating cleanly
    IO_RUNNING=$(mysql -h "${REPLICA_HOST}" -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_IO_Running:/ {print $2}' || true)
    SQL_RUNNING=$(mysql -h "${REPLICA_HOST}" -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_SQL_Running:/ {print $2}' || true)

    if [ "${IO_RUNNING}" = "Yes" ] && [ "${SQL_RUNNING}" = "Yes" ]; then
        echo "[Shard ${SHARD}] Binlog replication ${PRIMARY_HOST} -> ${REPLICA_HOST} already active."
    else
        echo "[Shard ${SHARD}] Configuring GTID binlog replication ${PRIMARY_HOST} -> ${REPLICA_HOST}..."
        mysql -h "${REPLICA_HOST}" -uroot -p"${ROOT_PASS}" <<EOSQL
STOP REPLICA;
RESET REPLICA ALL;
CHANGE REPLICATION SOURCE TO
    SOURCE_HOST='${PRIMARY_HOST}',
    SOURCE_PORT=3306,
    SOURCE_USER='${REPL_USER}',
    SOURCE_PASSWORD='${REPL_PASS}',
    SOURCE_AUTO_POSITION=1,
    GET_SOURCE_PUBLIC_KEY=1;
START REPLICA;
SET PERSIST read_only = ON;
SET PERSIST super_read_only = ON;
EOSQL
        echo "[Shard ${SHARD}] Replication started."
    fi
done

echo "[ProxySQL] Waiting for pc1-proxysql admin interface..."
until mysql -h pc1-proxysql -P 6032 -uradmin -pradmin -e "SELECT 1;" >/dev/null 2>&1; do
    sleep 2
done

mysql -h pc1-proxysql -P 6032 -uradmin -pradmin <<EOSQL
LOAD MYSQL USERS TO RUNTIME;
LOAD MYSQL SERVERS TO RUNTIME;
LOAD MYSQL QUERY RULES TO RUNTIME;
SAVE MYSQL USERS TO DISK;
SAVE MYSQL SERVERS TO DISK;
SAVE MYSQL QUERY RULES TO DISK;
EOSQL

echo "============================================================"
echo "  PC 1 - ALL 5 SHARDS & PROXYSQL READY                      "
echo "============================================================"
