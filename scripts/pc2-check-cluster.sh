#!/bin/bash
set -e

ROOT_PASS="root_pass_2026"

echo "=================================================================="
echo "  PC 2 (BACKUP SERVER) - HEALTH, STANDBY & INTER-PC REPL STATUS   "
echo "=================================================================="

echo -e "\n[1] Edge, Security & Load Balancer Tier:"
for C in pc2-cdn pc2-waf pc2-lb pc2-redis pc2-proxysql; do
    STATUS=$(docker inspect --format='{{.State.Status}}{{if .State.Health}} ({{.State.Health.Status}}){{end}}' "${C}" 2>/dev/null) || STATUS="not running"
    printf "  %-16s : %s\n" "${C}" "${STATUS}"
done

echo -e "\n[2] Login Server (Auth 1-2) & Application Autoscaler Pool (App 1-5):"
for C in pc2-auth1 pc2-auth2 pc2-app1 pc2-app2 pc2-app3 pc2-app4 pc2-app5; do
    STATUS=$(docker inspect --format='{{.State.Status}}{{if .State.Health}} ({{.State.Health.Status}}){{end}}' "${C}" 2>/dev/null) || STATUS="scaled-down / inactive"
    printf "  %-16s : %s\n" "${C}" "${STATUS}"
done

echo -e "\n[3] MySQL 5-Shard Standby Primary (from PC 1) & Local Replica Status:"
for SHARD in 1 2 3 4 5; do
    MOD_VAL=$((SHARD - 1))
    P_NAME="pc2-s${SHARD}-primary"
    R_NAME="pc2-s${SHARD}-replica"

    echo "  --- SHARD ${SHARD} (salinan | user_id mod 5 = ${MOD_VAL}) ---"
    if docker ps --format '{{.Names}}' | grep -q "^${P_NAME}$"; then
        RO_P=$(docker exec "${P_NAME}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT @@read_only;" 2>/dev/null || echo "?")
        U_P=$(docker exec "${P_NAME}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT COUNT(*) FROM digitalbank.users;" 2>/dev/null || echo "?")
        REPL_P=$(docker exec "${P_NAME}" mysql -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Source_Host:|Replica_IO_Running:|Replica_SQL_Running:|Seconds_Behind_Source:/ {printf "%s=%s ", $1, $2}' || true)
        echo "    Standby Primary (${P_NAME}) : ONLINE | read_only=${RO_P} | Users=${U_P} | ${REPL_P:-Active Primary (Takeover)}"
    else
        echo "    Standby Primary (${P_NAME}) : OFFLINE / STOPPED"
    fi

    if docker ps --format '{{.Names}}' | grep -q "^${R_NAME}$"; then
        RO_R=$(docker exec "${R_NAME}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT @@read_only;" 2>/dev/null || echo "?")
        U_R=$(docker exec "${R_NAME}" mysql -uroot -p"${ROOT_PASS}" -N -e "SELECT COUNT(*) FROM digitalbank.users;" 2>/dev/null || echo "?")
        REPL_R=$(docker exec "${R_NAME}" mysql -uroot -p"${ROOT_PASS}" -e "SHOW REPLICA STATUS\G" 2>/dev/null | awk '/Replica_IO_Running:|Replica_SQL_Running:|Seconds_Behind_Source:/ {printf "%s=%s ", $1, $2}' || true)
        echo "    Local Replica   (${R_NAME}) : ONLINE | read_only=${RO_R} | Users=${U_R} | ${REPL_R:-Standalone}"
    else
        echo "    Local Replica   (${R_NAME}) : OFFLINE / STOPPED"
    fi
done

echo -e "\n=================================================================="
