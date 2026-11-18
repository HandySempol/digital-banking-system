#!/bin/bash
set -e

echo "============================================================"
echo "    RESET CLUSTER KE KONDISI AWAL (SEBELUM FAILOVER)       "
echo "============================================================"

echo "[1/3] Menghentikan container dan menghapus volume lama..."
docker compose down -v

echo "[2/3] Menyalakan kembali cluster baru (Primary + 2 Standby Replicas)..."
docker compose up -d --build

echo "[3/3] Menunggu inisialisasi streaming replication (15 detik)..."
sleep 15

echo "============================================================"
echo " Cluster telah di-reset! Siap untuk pengujian demo kembali. "
echo "============================================================"
./scripts/check-cluster.sh
