#!/bin/bash
set -e

echo "============================================================"
echo "    POSTGRESQL HIGH AVAILABILITY - CLUSTER STATUS CHECK     "
echo "============================================================"

echo -e "\n[1] Checking PostgreSQL Primary (digital-banking-db-primary):"
if docker ps --format '{{.Names}}' | grep -q "^digital-banking-db-primary$"; then
    docker exec digital-banking-db-primary psql -U postgres -d digitalbank -c \
    "SELECT pg_is_in_recovery() AS in_recovery, client_addr, state, sync_state FROM pg_stat_replication;" 2>/dev/null || echo "Primary is not accessible"
else
    echo "Primary container is STOPPED (Simulated Failure / Offline)"
fi

echo -e "\n[2] Checking PostgreSQL Replica 1 (digital-banking-db-replica-1):"
if docker ps --format '{{.Names}}' | grep -q "^digital-banking-db-replica-1$"; then
    docker exec digital-banking-db-replica-1 psql -U postgres -d digitalbank -c \
    "SELECT pg_is_in_recovery() AS is_standby;" 2>/dev/null || echo "Replica 1 is not accessible"
else
    echo "Replica 1 container is STOPPED"
fi

echo -e "\n[3] Checking PostgreSQL Replica 2 (digital-banking-db-replica-2):"
if docker ps --format '{{.Names}}' | grep -q "^digital-banking-db-replica-2$"; then
    docker exec digital-banking-db-replica-2 psql -U postgres -d digitalbank -c \
    "SELECT pg_is_in_recovery() AS is_standby;" 2>/dev/null || echo "Replica 2 is not accessible"
else
    echo "Replica 2 container is STOPPED"
fi

echo -e "\n============================================================"
