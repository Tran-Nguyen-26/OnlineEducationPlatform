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
# An instance created before the AI Tutor stack existed has no AI secrets in .env.prod, and docker-compose.prod.yml would fall back
# to its public "change_me" defaults. Generate random ones once and keep them (the ai-postgres volume is created with this password).
add_secret() {  # $1 = variable name
  grep -q "^$1=" .env.prod || { echo "$1=$(openssl rand -hex 20)" >> .env.prod; echo "== generated $1 in .env.prod"; }
}
add_secret AI_DB_PASSWORD
add_secret AI_TUTOR_SERVICE_JWT_SECRET
grep -q '^AI_DB_NAME=' .env.prod || printf 'AI_DB_NAME=oep_ai\nAI_DB_USER=oep_ai\n' >> .env.prod
set -a; . ./.env.prod; set +a
mkdir -p /opt/oep-backups
DUMP="/opt/oep-backups/oep-$(date -u +%Y%m%dT%H%M%SZ)-before-${SHA:0:7}.sql.gz"
docker exec oep-prod-postgres-1 pg_dump -U "$DB_USER" -d "$DB_NAME" | gzip > "$DUMP"
[ "$(gunzip -c "$DUMP" | grep -c 'dump complete')" = 1 ] || { echo "backup is incomplete, aborting before any change"; exit 4; }
echo "== backup ok: $DUMP ($(du -h "$DUMP" | cut -f1))"
ls -t /opt/oep-backups/*.sql.gz | tail -n +11 | xargs -r rm -f   # keep the 10 most recent

COMPOSE="docker compose -f docker-compose.prod.yml -f docker-compose.aws.yml -f docker-compose.demo.yml --env-file .env.prod"

healthy() {   # every container healthy, nginx up, and the backend answering through gateway -> core-lms -> database
  # (/actuator/ is blocked by nginx on purpose; the old check hit it and only ever received the SPA's index.html)
  for _ in $(seq 1 72); do
    if ! docker ps --filter name=oep-prod --format '{{.Status}}' | grep -qE 'starting|unhealthy|Restarting' \
       && curl -fsS -m 5 http://localhost/healthz >/dev/null \
       && curl -fsS -m 10 http://localhost/api/public/overview >/dev/null; then
      return 0
    fi
    sleep 5
  done
  return 1
}

reset_score_sync_queue() {
  # RabbitMQ refuses to redeclare a queue with different arguments (PRECONDITION_FAILED), and the worker then crash-loops.
  # oep.worker.score-sync gained a dead-letter exchange between releases (or loses it again on a rollback). While it is EMPTY
  # it is safe to drop: the worker declares it again with its own arguments when it starts. Never drop a queue with messages.
  local q=oep.worker.score-sync msgs
  msgs=$(docker exec oep-prod-rabbitmq-1 rabbitmqctl list_queues -q name messages 2>/dev/null | awk -v q="$q" '$1==q {print $2}')
  if [ -z "$msgs" ]; then return 0; fi                 # queue does not exist yet
  if [ "$msgs" != "0" ]; then echo "refusing to drop $q: it holds $msgs message(s)"; return 1; fi
  $COMPOSE stop worker-service                         # a running worker would re-create it with the OLD arguments
  docker exec oep-prod-rabbitmq-1 rabbitmqctl delete_queue "$q"
  echo "== dropped the empty queue $q (the worker re-declares it on start)"
}

release() {   # $1 = commit to run
  ( cd /opt/oep && git fetch --depth 1 origin "$1" && git reset --hard "$1" )
  $COMPOSE build
  reset_score_sync_queue
  $COMPOSE up -d
}

if release "$SHA" && healthy; then
  docker image prune -f >/dev/null || true
  echo "== DEPLOYED $(cd /opt/oep && git log -1 --format='%h %s')"
  docker ps --format '{{.Names}} {{.Status}}'
  exit 0
fi

echo "== NEW VERSION DID NOT BECOME HEALTHY - rolling back the code to ${PREV:0:7}"
DIAG_FILE="/tmp/oep-deploy-failure-${SHA:0:7}.log"
{
  docker ps -a --filter name=oep-prod --format '{{.Names}} {{.Status}}'
  for c in $(docker ps -a --filter name=oep-prod --format '{{.Names}}'); do
    logs=$(docker logs --tail 25 "$c" 2>&1 | grep -iE 'error|exception|failed|drift|oom|killed' | tail -n 8 || true)
    if [ -n "$logs" ]; then
      echo "--- $c ---"
      echo "$logs"
    fi
  done
} | tee "$DIAG_FILE"
release "$PREV" || true
if healthy; then echo "== ROLLED BACK to ${PREV:0:7} and healthy (DB dump kept: $DUMP)"; else echo "== ROLLBACK ALSO UNHEALTHY - manual intervention needed (DB dump: $DUMP)"; fi
echo "== FAILURE SUMMARY (captured before rollback) =="
cat "$DIAG_FILE" || true
rm -f "$DIAG_FILE" || true
exit 1
