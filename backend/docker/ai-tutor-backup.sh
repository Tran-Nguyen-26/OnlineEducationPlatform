#!/bin/sh
set -eu

mkdir -p /backups
last_backup=0
while :; do
  now=$(date -u +%s)
  if [ "$((now - last_backup))" -ge 86400 ]; then
    name="oep_ai_$(date -u +%Y%m%dT%H%M%SZ).dump"
    pg_dump -Fc -f "/backups/$name.partial" oep_ai
    pg_restore -l "/backups/$name.partial" >/dev/null
    mv "/backups/$name.partial" "/backups/$name"
    last_backup=$now
    echo "AI Tutor backup completed: $name"
  fi
  # Prune one hour early so the next hourly pass stays within the 14-day policy.
  find /backups -maxdepth 1 -type f -name 'oep_ai_*.dump' -mmin +20099 -delete
  find /backups -maxdepth 1 -type f -name 'oep_ai_*.dump.partial' -mmin +60 -delete
  sleep 3600
done
