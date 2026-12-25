#!/usr/bin/env bash
# Builds the API image and checks it the way Railway will run it: fresh database, restart on a filled one,
# and a missing secret. Uses throwaway containers and test-only values; needs Docker and openssl.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NET=kpi365-check DB=kpi365-check-db API=kpi365-check-api IMAGE=kpi365-api:check PORT=18080
WORK="$(mktemp -d)"
fail() { echo "FAIL: $*"; docker logs "$API" 2>&1 | tail -40 || true; exit 1; }
cleanup() { docker rm -f "$API" "$DB" >/dev/null 2>&1 || true; docker network rm "$NET" >/dev/null 2>&1 || true; rm -rf "$WORK"; }
trap cleanup EXIT
cleanup; WORK="$(mktemp -d)"

echo "== build image"
docker build -q -t "$IMAGE" "$ROOT/backend" >/dev/null

echo "== start postgres 18"
docker network create "$NET" >/dev/null
docker run -d --name "$DB" --network "$NET" -e POSTGRES_PASSWORD=check-admin -e POSTGRES_DB=kpi365 postgres:18-alpine >/dev/null
for _ in $(seq 60); do docker exec "$DB" pg_isready -U postgres -d kpi365 >/dev/null 2>&1 && break; sleep 1; done

openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$WORK/private.pem" 2>/dev/null
openssl pkey -in "$WORK/private.pem" -pubout -out "$WORK/public.pem" 2>/dev/null
echo "not a key" > "$WORK/broken.pem"

run_api() { # yes | no | broken (the private key), then extra docker args
  local with_key=$1; shift
  local args=(--network "$NET" -e PORT=8080
    -e KPI365_DB_URL="jdbc:postgresql://$DB:5432/kpi365" -e KPI365_DB_ADMIN_USER=postgres -e KPI365_DB_ADMIN_PASSWORD=check-admin
    -e KPI365_APP_DB_PASSWORD=check-app -e KPI365_APP_BASE_URL=http://localhost:5173
    -e KPI365_JWT_PUBLIC_KEY="$(cat "$WORK/public.pem")"
    -e KPI365_PLATFORM_OWNER_EMAIL=owner@check.test -e KPI365_PLATFORM_OWNER_PASSWORD=check-owner-pass)
  [ "$with_key" = yes ] && args+=(-e KPI365_JWT_PRIVATE_KEY="$(cat "$WORK/private.pem")")
  [ "$with_key" = broken ] && args+=(-e KPI365_JWT_PRIVATE_KEY="$(cat "$WORK/broken.pem")")
  docker run "$@" "${args[@]}" "$IMAGE"
}

wait_ready() {
  for _ in $(seq 120); do
    [ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$PORT/q/health/ready")" = 200 ] && return 0
    sleep 1
  done
  return 1
}

sql() { docker exec "$DB" psql -U postgres -d kpi365 -tAc "$1"; }

echo "== container_startsTwice_sameDatabase"
run_api yes -d --name "$API" -p "$PORT:8080" >/dev/null
wait_ready || fail "API never became ready on an empty database"
[ "$(sql "select max(version::int) from flyway_schema_history")" = 4 ] || fail "migrations not at v4"
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
  -d '{"email":"owner@check.test","password":"check-owner-pass"}' "http://localhost:$PORT/api/auth/login")
[ "$code" = 200 ] || fail "platform owner could not sign in ($code)"
docker restart "$API" >/dev/null
wait_ready || fail "API not ready after restart"
[ "$(sql "select count(*) from platform_owner")" = 1 ] || fail "platform owner created twice"
[ "$(sql "select count(*) from flyway_schema_history where success")" = 4 ] || fail "migrations ran again"
[ "$(docker exec "$API" id -u)" != 0 ] || fail "container runs as root"
# Railway bills for memory used, and the container may see the whole host: the heap must have a fixed ceiling
heap=$(docker exec "$API" sh -c 'java -XX:+PrintFlagsFinal -version 2>/dev/null' | awk '/ MaxHeapSize /{print $4}')
[ -n "$heap" ] && [ "$heap" -le $((768 * 1024 * 1024)) ] || fail "heap ceiling is $heap bytes; expected at most 768 MB"
echo "PASS"
docker rm -f "$API" >/dev/null

must_fail_naming() { # key mode, variable that must be named
  set +e
  out=$(timeout 120 bash -c "$(declare -f run_api); NET=$NET DB=$DB IMAGE=$IMAGE WORK=$WORK; run_api $1 --rm --name $API" 2>&1)
  status=$?
  set -e
  [ $status -ne 0 ] && [ $status -ne 124 ] || fail "API did not stop for a $1 private key (status $status)"
  echo "$out" | grep -q "$2" || { echo "$out" | tail -20; fail "startup error does not name $2"; }
}

echo "== prodConfig_missingKey_failsFast"
must_fail_naming no KPI365_JWT_PRIVATE_KEY
echo "PASS"
echo "== prodConfig_brokenKey_failsFast"
must_fail_naming broken KPI365_JWT_PRIVATE_KEY
echo "PASS"
echo "All container checks passed."
