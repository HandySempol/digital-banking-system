#!/bin/bash
set -e

echo "=== Starting PostgreSQL Replica Initialization ==="

# Wait for Primary to accept connections
until pg_isready -h postgres-primary -p 5432 -U postgres; do
  echo "Waiting for PostgreSQL Primary to be ready..."
  sleep 2
done

# If database has not been cloned yet, clone using pg_basebackup
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  echo "Cloning Primary data directory using pg_basebackup..."
  rm -rf "$PGDATA"/*
  PGPASSWORD=replicator_password pg_basebackup -h postgres-primary -p 5432 -U replicator -D "$PGDATA" -Fp -Xs -R
  chmod 700 "$PGDATA"
  echo "Basebackup completed. Standby configuration generated."
fi

# Run Postgres server as Standby (read-only hot_standby)
exec docker-entrypoint.sh postgres -c hot_standby=on
