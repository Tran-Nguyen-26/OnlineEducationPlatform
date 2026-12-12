#!/usr/bin/env bash
# Loads the idempotent 1,000-student + 30-course demo scale dataset into PostgreSQL (<5s, zero BCrypt CPU overhead).
# Works for both local Docker Compose and EC2 Free Plan deployments.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
CONTAINER="${POSTGRES_CONTAINER:-oep-prod-postgres-1}"
DB_USER="${DB_USER:-oep}"
DB_NAME="${DB_NAME:-oep}"

if [ -f "$SCRIPT_DIR/../.env.prod" ]; then
  set -a
  # shellcheck disable=SC1091
  source "$SCRIPT_DIR/../.env.prod"
  set +a
  DB_USER="${DB_USER:-oep}"
  DB_NAME="${DB_NAME:-oep}"
fi

docker exec -i "$CONTAINER" psql -U "$DB_USER" -d "$DB_NAME" < "$SCRIPT_DIR/seed-scale-demo.sql"
