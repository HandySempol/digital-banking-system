#!/bin/sh
set -e

BACKUP_DIR="/backups"
mkdir -p "$BACKUP_DIR"

TIMESTAMP=$(date +"%Y%m%d_%H%M%S")
BACKUP_FILE="${BACKUP_DIR}/digitalbank_${TIMESTAMP}.sql"

echo "[$(date)] Starting automated backup for digitalbank database..."

# Wait for database
until pg_isready -h postgres-primary -p 5432 -U postgres; do
  echo "Waiting for PostgreSQL Primary..."
  sleep 3
done

PGPASSWORD=1234 pg_dump -h postgres-primary -U postgres -d digitalbank -f "$BACKUP_FILE"

echo "[$(date)] Backup completed successfully: $BACKUP_FILE"

# Keep only the last 7 backup files
cd "$BACKUP_DIR" && ls -t digitalbank_*.sql 2>/dev/null | tail -n +8 | xargs -r rm -f
