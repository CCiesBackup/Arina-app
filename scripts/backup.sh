#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
compose=(docker compose)
if [[ -n ${STUDY_ENV_FILE:-} ]]; then compose+=(--env-file "$STUDY_ENV_FILE"); fi
folder="${1:-backups}"
mkdir -p "$folder"
name="hamburg-study-$(date -u +%Y%m%d-%H%M%S)-$(openssl rand -hex 4).dump"
remote="/tmp/$name"
trap '"${compose[@]}" exec -T postgres rm -f "$remote"' EXIT
"${compose[@]}" exec -T postgres sh -ec 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc -f "$1" && pg_restore --list "$1" >/dev/null' sh "$remote"
"${compose[@]}" cp "postgres:$remote" "$folder/$name.partial"
test -s "$folder/$name.partial"
mv "$folder/$name.partial" "$folder/$name"
printf '%s\n' "$folder/$name"
