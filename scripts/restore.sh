#!/usr/bin/env bash
set -euo pipefail
source_file="${1:?Usage: bash scripts/restore.sh PATH NEW_DATABASE}"
database="${2:?Specify a new database name}"
[[ $database =~ ^[a-z][a-z0-9_]{0,62}$ ]] || { printf '%s\n' 'Invalid database name' >&2; exit 1; }
source_file="$(cd "$(dirname "$source_file")" && pwd)/$(basename "$source_file")"
cd "$(dirname "$0")/.."
compose=(docker compose)
if [[ -n ${STUDY_ENV_FILE:-} ]]; then compose+=(--env-file "$STUDY_ENV_FILE"); fi
remote="/tmp/restore-$(openssl rand -hex 8).dump"
trap '"${compose[@]}" exec -T postgres rm -f "$remote"' EXIT
"${compose[@]}" cp "$source_file" "postgres:$remote"
"${compose[@]}" exec -T postgres sh -ec 'pg_restore --list "$1" >/dev/null && createdb -U "$POSTGRES_USER" "$2" && pg_restore -U "$POSTGRES_USER" --single-transaction --exit-on-error --no-owner --no-acl -d "$2" "$1"' sh "$remote" "$database"
printf 'Restored database: %s\n' "$database"
