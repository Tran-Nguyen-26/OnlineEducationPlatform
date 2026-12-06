#!/usr/bin/env bash
# Runs ON the demo EC2 instance (sent by the "Deploy to EC2" workflow through SSM).
#   1. verifies the target commit, 2. backs up PostgreSQL, 3. moves /opt/oep to the commit,
#   4. rebuilds and restarts the stack, 5. waits for health, 6. rolls back to the previous commit if it never gets healthy.
# Database migrations are forward-only: a rollback restores the CODE; restore the dump by hand if a migration must be undone.
set -euo pipefail

SHA="${1:?usage: ec2-deploy.sh <40-char commit sha>}"
[[ "$SHA" =~ ^[0-9a-f]{40}$ ]] || { echo "refusing: '$SHA' is not a full commit sha"; exit 2; }

LOG="/var/log/oep-deploy-$(date -u +%Y%m%dT%H%M%SZ).log"
exec > >(tee -a "$LOG") 2>&1
echo "== deploy $SHA  ($(date -u +%FT%TZ))"

cd /opt/oep
PREV="$(git rev-parse HEAD)"
echo "== currently running: $(git log -1 --format='%h %s' "$PREV")"
if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo "refusing: tracked files on the server were modified by hand:"; git status --porcelain --untracked-files=no | head; exit 3
fi

cd backend
set -a; . ./.env.prod; set +a
mkdir -p /opt/oep-backups
DUMP="/opt/oep-backups/oep-$(date -u +%Y%m%dT%H%M%SZ)-before-${SHA:0:7}.sql.gz"
docker exec oep-prod-postgres-1 pg_dump -U "$DB_USER" -d "$DB_NAME" | gzip > "$DUMP"
[ "$(gunzip -c "$DUMP" | grep -c 'dump complete')" = 1 ] || { echo "backup is incomplete, aborting before any change"; exit 4; }
echo "== backup ok: $DUMP ($(du -h "$DUMP" | cut -f1))"
ls -t /opt/oep-backups/*.sql.gz | tail -n +11 | xargs -r rm -f   # keep the 10 most recent

COMPOSE="docker compose -f docker-compose.prod.yml -f docker-compose.aws.yml -f docker-compose.demo.yml --env-file .env.prod"

healthy() {   # every container healthy and the public API answering through nginx
  for _ in $(seq 1 72); do
    if ! docker ps --filter name=oep-prod --format '{{.Status}}' | grep -qE 'starting|unhealthy|Restarting' \
       && curl -fsS -m 5 http://localhost/actuator/health >/dev/null \
       && curl -fsS -m 10 http://localhost/api/public/overview >/dev/null; then
      return 0
    fi
    sleep 5
  done
  return 1
}

release() {   # $1 = commit to run
  ( cd /opt/oep && git fetch --depth 1 origin "$1" && git reset --hard "$1" )
  $COMPOSE build
  $COMPOSE up -d
}

if release "$SHA" && healthy; then
  docker image prune -f >/dev/null || true
  echo "== DEPLOYED $(cd /opt/oep && git log -1 --format='%h %s')"
  docker ps --format '{{.Names}} {{.Status}}'
  exit 0
fi

echo "== NEW VERSION DID NOT BECOME HEALTHY - rolling back the code to ${PREV:0:7}"
docker ps --format '{{.Names}} {{.Status}}'
for c in $(docker ps -a --filter name=oep-prod --format '{{.Names}}'); do
  docker logs --tail 15 "$c" 2>&1 | grep -iE 'error|exception|failed' | head -3 | sed "s/^/[$c] /" || true
done
release "$PREV" || true
if healthy; then echo "== ROLLED BACK to ${PREV:0:7} and healthy (DB dump kept: $DUMP)"; else echo "== ROLLBACK ALSO UNHEALTHY - manual intervention needed (DB dump: $DUMP)"; fi
exit 1
