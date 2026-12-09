#!/bin/bash
set -e

# =====================================================================
# PC 2 (BACKUP SERVER) - CLEAN RESET & STARTUP
# Usage:
#   PC1_IP=192.168.1.10 ./scripts/pc2-reset-cluster.sh
# =====================================================================

if [ -z "${PC1_IP}" ]; then
    echo "WARNING: PC1_IP is not set! Inter-PC replication from PC 1 will not be connected yet."
    echo "Example: PC1_IP=192.168.1.10 ./scripts/pc2-reset-cluster.sh"
    echo ""
fi

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "${PROJECT_DIR}"

cat > "${PROJECT_DIR}/docker/lb/upstreams/apps.pc2.conf" <<'EOF'
# Managed dynamically by PC 2 Autoscaler (3-5 instances: pc2-app1..pc2-app5)
upstream pc2_app_servers {
    least_conn;
    server pc2-app1:8080 max_fails=2 fail_timeout=5s;
    server pc2-app2:8080 max_fails=2 fail_timeout=5s;
    server pc2-app3:8080 max_fails=2 fail_timeout=5s;
    keepalive 64;
}
EOF

echo "[1/3] Stopping PC 2 containers and removing old volumes..."
docker compose -f docker-compose.pc2.yml --profile scale down -v --remove-orphans

echo "[2/3] Building Spring Boot application image (digital-banking-system:pc2)..."
docker compose -f docker-compose.pc2.yml build pc2-auth1

echo "[3/3] Starting all PC 2 Standby services..."
PC1_IP="${PC1_IP:-}" docker compose -f docker-compose.pc2.yml up -d

echo "============================================================"
echo "  PC 2 STANDBY CLUSTER STARTED. Check status with:"
echo "    ./scripts/pc2-check-cluster.sh"
echo "============================================================"
