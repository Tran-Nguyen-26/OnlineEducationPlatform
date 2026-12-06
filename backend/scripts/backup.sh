#!/usr/bin/env bash
# Logical backup of the OEP database + AI Tutor pgvector database.
# Usage: scripts/backup.sh [outdir]
# Restore: scripts/restore.sh <backup.sql.gz> [target_db] [oep|oep_ai]
set -euo pipefail
OUT="${1:-./backups}"; STAMP="$(date +%Y%m%d-%H%M%S)"; mkdir -p "$OUT"
PG="${PG_CONTAINER:-oep-prod-postgres-1}"
DB_USER="${DB_USER:-oep}"
DB_NAME="${DB_NAME:-oep}"
docker exec "$PG" pg_dump -U "$DB_USER" -d "$DB_NAME" --no-owner --format=plain | gzip > "$OUT/oep-$STAMP.sql.gz"
# keep the 14 most recent backups
ls -1t "$OUT"/oep-[0-9]*.sql.gz | tail -n +15 | xargs -r rm -f
echo "Backup written: $OUT/oep-$STAMP.sql.gz ($(du -h "$OUT/oep-$STAMP.sql.gz" | cut -f1))"

AI_PG="${AI_PG_CONTAINER:-oep-prod-ai-postgres-1}"
AI_DB_USER="${AI_DB_USER:-oep_ai}"
AI_DB_NAME="${AI_DB_NAME:-oep_ai}"
if docker ps --format '{{.Names}}' | grep -qx "$AI_PG"; then
  docker exec "$AI_PG" pg_dump -U "$AI_DB_USER" -d "$AI_DB_NAME" --no-owner --format=plain | gzip > "$OUT/oep-ai-$STAMP.sql.gz"
  ls -1t "$OUT"/oep-ai-[0-9]*.sql.gz | tail -n +15 | xargs -r rm -f
  echo "AI backup written: $OUT/oep-ai-$STAMP.sql.gz ($(du -h "$OUT/oep-ai-$STAMP.sql.gz" | cut -f1))"
fi
