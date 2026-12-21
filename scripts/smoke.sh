#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

if [[ ! -f .env ]]; then
  printf 'Copy .env.example to .env before running this check.\n' >&2
  exit 1
fi

command -v docker >/dev/null
command -v curl >/dev/null
command -v python3 >/dev/null

compose=(docker compose)
"${compose[@]}" config --quiet
"${compose[@]}" up --build --wait --wait-timeout 180

backend_port=$("${compose[@]}" port backend 8080)
frontend_port=$("${compose[@]}" port frontend 5173)

check_health() {
  curl -fsS "$1" | python3 -c 'import json, sys
health = json.load(sys.stdin)
status = health.get("status")
if status != "UP":
    sys.exit(f"Expected UP, got {status}")'
}

check_health "http://${backend_port}/actuator/health"
check_health "http://${frontend_port}/actuator/health"
curl -fsS "http://${frontend_port}/" >/dev/null
printf 'VisitLog smoke passed: MySQL readiness, backend health, frontend page and proxy.\n'
