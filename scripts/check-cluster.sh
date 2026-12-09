#!/bin/bash
set -e

ROOT_PASS="root_pass_2026"

echo "=================================================================="
echo "  PC 1 (SERVER UTAMA) - FULL ARCHITECTURE HEALTH & SHARD STATUS   "
echo "=================================================================="

echo -e "\n[1] Edge, Security & Load Balancer Tier:"
for C in pc1-cdn pc1-waf pc1-lb pc1-redis pc1-proxysql; do
    STATUS=$(docker inspect --format='{{.State.Status}}{{if .State.Health}} ({{.State.Health.Status}}){{end}}' "${C}" 2>/dev/null || echo "not running")
    printf "  %-16s : %s\n" "${C}" "${STATUS}"
done

echo -e "\n[2] Login Server (Auth 1-2) & Application Autoscaler Pool (App 1-5):"
for C in pc1-auth1 pc1-auth2 pc1-app1 pc1-app2 pc1-app3 pc1-app4 pc1-app5; do
    STATUS=$(docker inspect --format='{{.State.Status}}{{if .State.Health}} ({{.State.Health.Status}}){{end}}' "${C}" 2>/dev/null) || STATUS="scaled-down / inactive"
    printf "  %-16s : %s\n" "${C}" "${STATUS}"
done

echo -e "\n[3] ProxySQL Runtime Shard Hostgroups (Writer: 10..50 | Reader: 11..51):"
if docker ps --format '{{.Names}}' | grep -q '^pc1-proxysql$'; then
    docker exec pc1-proxysql mysql -h 127.0.0.1 -P 6032 -uadmin -padmin -t -e \
        "SELECT hostgroup_id, hostname, port, status, weight FROM runtime_mysql_servers ORDER BY hostgroup_id, weight DESC;" 2>/dev/null || echo "  ProxySQL admin unreachable"
fi

echo -e "\n[4] MySQL 5-Shard Primary & Binlog Replica Status:"
for SHARD in 1 2 3 4 5; do
    MOD_VAL=$((SHARD - 1))
    PORT_EXT=$((3310 + SHARD))
    P_NAME="pc1-s${SHARD}-primary"
    R_NAME="pc1-s${SHARD}-replica"

    echo "  --- SHARD ${SHARD} (user_id mod 5 = ${MOD_VAL} | Inter-PC Port ${PORT_EXT}) ---"
    if docker ps --format '{{.Names}}' | grep -q "^${P_NAME}$"; then
        U_COUNT=$(docker exec "${P_NAME}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT COUNT(*) FROM digitalbank.users;" 2>/dev/null || echo "?")
        echo "    Primary (${P_NAME}) : ONLINE | Users=${U_COUNT}"
    else
        echo "    Primary (${P_NAME}) : OFFLINE / STOPPED"
    fi

    if docker ps --format '{{.Names}}' | grep -q "^${R_NAME}$"; then
        REPL_INFO=$(docker exec "${R_NAME}" mysql -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_IO_Running:|Replica_SQL_Running:|Seconds_Behind_Source:/ {printf "%s=%s ", $1, $2}' || true)
        RO_FLAG=$(docker exec "${R_NAME}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT @@read_only;" 2>/dev/null || echo "?")
        U_COUNT_R=$(docker exec "${R_NAME}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT COUNT(*) FROM digitalbank.users;" 2>/dev/null || echo "?")
        echo "    Replica (${R_NAME}) : ONLINE | read_only=${RO_FLAG} | Users=${U_COUNT_R} | ${REPL_INFO:-Promoted/Standalone}"
    else
        echo "    Replica (${R_NAME}) : OFFLINE / STOPPED"
    fi
done

echo -e "\n=================================================================="
