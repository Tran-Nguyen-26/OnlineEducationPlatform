#!/usr/bin/env bash
# Restores a backup into a NEW database (default oep_restore / oep_ai_restore) so it can be verified before cut-over (restore drill).
# Usage: scripts/restore.sh <backup.sql.gz> [target_db] [oep|oep_ai]
set -euo pipefail
FILE="${1:?usage: restore.sh <backup.sql.gz> [target_db] [oep|oep_ai]}"
KIND="${3:-oep}"
if [[ "$KIND" != "oep" && "$KIND" != "oep_ai" ]]; then
  echo "Invalid database kind: $KIND (expected oep or oep_ai)" >&2
  exit 1
fi
if [[ "$KIND" == "oep_ai" ]]; then
  DB="${2:-oep_ai_restore}"
  PG="${AI_PG_CONTAINER:-oep-prod-ai-postgres-1}"
  PG_USER="${AI_DB_USER:-oep_ai}"
else
  DB="${2:-oep_restore}"
  PG="${PG_CONTAINER:-oep-prod-postgres-1}"
  PG_USER="${DB_USER:-oep}"
fi
if [[ ! "$DB" =~ ^[a-zA-Z0-9_]+$ ]]; then
  echo "Invalid database name: $DB" >&2
  exit 1
fi
docker exec "$PG" psql -U "$PG_USER" -d postgres -c "DROP DATABASE IF EXISTS \"$DB\"" -c "CREATE DATABASE \"$DB\""
if [[ "$KIND" == "oep_ai" ]]; then
  docker exec "$PG" psql -U "$PG_USER" -d "$DB" -c "CREATE EXTENSION IF NOT EXISTS vector"
fi
gunzip -c "$FILE" | docker exec -i "$PG" psql -U "$PG_USER" -d "$DB" -q -v ON_ERROR_STOP=1 >/dev/null
echo "Restored ($KIND) into $DB. Row counts:"
if [[ "$KIND" == "oep_ai" ]]; then
  docker exec "$PG" psql -U "$PG_USER" -d "$DB" -At -c "select 'ai_source_revisions='||count(*) from ai_tutor.ai_source_revisions union all select 'ai_conversations='||count(*) from ai_tutor.ai_conversations union all select 'ai_messages='||count(*) from ai_tutor.ai_messages"
else
  docker exec "$PG" psql -U "$PG_USER" -d "$DB" -At -c "select 'users='||count(*) from users union all select 'courses='||count(*) from courses union all select 'enrollments='||count(*) from enrollments"
fi
