#!/bin/sh
set -e

BACKUP_FILE="$1"

if [ -z "$BACKUP_FILE" ]; then
  # Pick the latest backup file
  BACKUP_FILE=$(ls -t /backups/digitalbank_*.sql 2>/dev/null | head -n 1)
fi

if [ -z "$BACKUP_FILE" ] || [ ! -f "$BACKUP_FILE" ]; then
  echo "Error: No valid backup file found to restore!"
  exit 1
fi

echo "=== Restoring database from: $BACKUP_FILE ==="
PGPASSWORD=1234 psql -h postgres-primary -U postgres -d digitalbank < "$BACKUP_FILE"
echo "=== Database restore completed successfully! ==="
