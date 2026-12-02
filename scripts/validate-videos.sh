#!/usr/bin/env bash
set -euo pipefail
base="${1:-http://127.0.0.1:18081}"
read -rsp 'Passwort: ' password
printf '\n'
cookies="$(mktemp)"
trap 'rm -f -- "$cookies"' EXIT
printf '%s' "$password" | python3 -c 'import json,sys; print(json.dumps({"password":sys.stdin.read()}))' |
  curl -fsS -c "$cookies" -H 'X-Study-Request: 1' -H 'Content-Type: application/json' --data-binary @- "$base/api/admin/login"
unset password
result="$(curl -fsS -b "$cookies" -H 'X-Study-Request: 1' -X POST "$base/api/admin/videos/validate?real=true")"
curl -fsS -b "$cookies" -H 'X-Study-Request: 1' -X POST "$base/api/admin/logout"
printf '%s\n' "$result" | python3 -c 'import json,sys; data=json.load(sys.stdin); print(json.dumps(data,ensure_ascii=False,indent=2)); sys.exit(not data["ready"])'
