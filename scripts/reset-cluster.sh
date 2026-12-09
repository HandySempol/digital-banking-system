#!/bin/bash
set -e

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "${PROJECT_DIR}"

echo "============================================================"
echo "  RESETTING PC 1 FULL CLUSTER (CLEAN VOLUMES & RESTART)     "
echo "============================================================"

# Reset dynamic LB upstream back to default 3 instances (pc1-app1..pc1-app3)
cat > "${PROJECT_DIR}/docker/lb/upstreams/apps.conf" <<'EOF'
# Managed dynamically by Autoscaler (3-5 instances: pc1-app1..pc1-app5)
upstream pc1_app_servers {
    least_conn;
    server pc1-app1:8080 max_fails=2 fail_timeout=5s;
    server pc1-app2:8080 max_fails=2 fail_timeout=5s;
    server pc1-app3:8080 max_fails=2 fail_timeout=5s;
    keepalive 64;
}
EOF

echo "[1/3] Stopping containers and removing old volumes..."
docker compose --profile scale down -v --remove-orphans

echo "[2/3] Building Spring Boot application image (digital-banking-system:pc1)..."
docker compose build pc1-auth1

echo "[3/3] Starting all PC 1 services..."
docker compose up -d

echo "============================================================"
echo "  PC 1 CLUSTER STARTED. Check status with:"
echo "    ./scripts/check-cluster.sh"
echo "============================================================"
