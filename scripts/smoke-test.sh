#!/usr/bin/env bash
set -euo pipefail

PROJECT="${SMOKE_PROJECT:-cfc-smoke}"
BUILD="${SMOKE_BUILD:-1}"
TIMEOUT="${SMOKE_TIMEOUT:-180}"
KEEP="${SMOKE_KEEP:-0}"
export APP_PORT="${APP_PORT:-8080}" FIXTURE_PORT="${FIXTURE_PORT:-8089}" POSTGRES_PORT="${POSTGRES_PORT:-5432}"
export POSTGRES_USER="${POSTGRES_USER:-filtercollector}"

BASE="http://127.0.0.1:$APP_PORT"
API="$BASE/api/v1"
HEALTH="$BASE/actuator/health"
ADMIN="http://127.0.0.1:$FIXTURE_PORT/__admin"

ME_HOST="mediaexpert-fixture"
MM_HOST="mediamarkt-fixture"
ME_EXAMPLE_URL="http://mediaexpert-fixture:8080/agd-do-zabudowy/plyty-grzewcze"
ME_REAL_URL="http://mediaexpert-fixture:8080/agd-do-zabudowy/plyty-do-zabudowy"
MM_URL="http://mediamarkt-fixture:8080/pl/category/ekspresy-cisnieniowe-25687.html"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OVERRIDES="$ROOT/demo/wiremock/overrides"
WORK=""
CHECKS=0

PROJECTION='[.filters[] | {position, name, type, attributes: [.attributes[] | [.position, .value, .productCount]]}]'

EXPECTED_V1='[
  {"position":1,"name":"Status","type":"LIST","attributes":[[1,"Nowość",22],[2,"Dostępny",269],[3,"Niedostępny",10],[4,"Wysyłka w 24h",262]]},
  {"position":2,"name":"Producent","type":"LIST","attributes":[[1,"Amica",43],[2,"Amzchef",1],[3,"Beko",33],[4,"Bosch",35],[5,"Candy",2],[6,"Ciarko Design",5]]}
]'
EXPECTED_V2='[
  {"position":1,"name":"Status","type":"LIST","attributes":[[1,"Nowość",22],[2,"Dostępny",271],[3,"Niedostępny",10],[4,"Wysyłka w 24h",null]]},
  {"position":2,"name":"Producent","type":"LIST","attributes":[[1,"Amica",43],[2,"Amzchef",1],[3,"Beko",33],[4,"Bosch",36],[5,"Candy",2],[6,"Ciarko Design",5],[7,"Electrolux",0]]}
]'
EXPECTED_ME_REAL_NAMES='["DOSTĘPNOŚĆ","PROMOCJE","TOP HIT","RATY","MARKA","RODZAJ PŁYTY","KOLOR DOMINUJĄCY",
  "SZEROKOŚĆ [cm]","LICZBA PÓL GRZEWCZYCH","NAPIĘCIE ZASILANIA [V]","ŁĄCZENIE PÓL GRZEJNYCH","Z OKAPEM",
  "WYKONANIE PŁYTY GRZEWCZEJ","STEROWANIE PŁYTY GRZEWCZEJ","POŁĄCZENIE Z OKAPEM","RUSZT PŁYTY GRZEWCZEJ",
  "MOŻLIWOŚĆ MONTAŻU NA RÓWNI Z BLATEM","WSKAŹNIK CIEPŁA RESZTKOWEGO","PALNIK WOK","OCENA UŻYTKOWNIKÓW"]'
EXPECTED_MM_NAMES='["Promocje i oferty MediaMarkt","Cena","Marka","Dostępność","Ocena klienta","Rodzaj kawy",
  "Cechy szczególne","Zasilanie","Kolor dominujący","Kolor","Sprzedawca","Moc maksymalna","Współpraca ze SmartHome",
  "Szerokość wnęki","Liczba kubków","Głębokość","Pojemność zbiornika na wodę","Rozwiązania AI","Funkcje AI",
  "Stan produktu"]'

dc() { docker compose -p "$PROJECT" -f "$ROOT/compose.yaml" -f "$ROOT/compose.demo.yaml" "$@"; }

section() { printf '\n== %s\n' "$*"; }
ok() { CHECKS=$((CHECKS + 1)); printf '[ OK ] %s\n' "$*"; }
fail() { printf '[FAIL] %s\n' "$*" >&2; exit 1; }

request() {
  local method=$1 url=$2
  shift 2
  STATUS=$(curl -sS --max-time 300 -X "$method" -D "$WORK/headers" -o "$WORK/body" -w '%{http_code}' "$@" "$url") \
    || fail "$method $url: no HTTP response"
}

expect() {
  request "$1" "$2"
  [ "$STATUS" = "$3" ] || fail "$1 $2: expected HTTP $3, got $STATUS: $(head -c 400 "$WORK/body")"
}

check() {
  local filter=$1 description=$2
  shift 2
  jq -e "$@" "$filter" "$WORK/body" >/dev/null \
    || fail "$description; body: $(head -c 600 "$WORK/body")"
  ok "$description"
}

header() { tr -d '\r' < "$WORK/headers" | awk -v h="$(echo "$1" | tr '[:upper:]' '[:lower:]')" \
  'BEGIN { FS = ": " } tolower($1) == h { print $2 }'; }

scrape() { expect POST "$API/categories/$1/scrapes" 201; }

expect_location() {
  [ "$(header Location)" = "/api/v1/categories/$1/snapshots/$2/filters" ] \
    || fail "Location header '$(header Location)' does not point at snapshot $2 of category $1"
  ok "Location header points at the new snapshot $2"
}

fixture_override() {
  curl -fsS -o /dev/null -X POST -H 'Content-Type: application/json' --data-binary "@$1" "$ADMIN/mappings" \
    || fail "could not post fixture override $1"
}

fixture_reset() { curl -fsS -o /dev/null -X POST "$ADMIN/mappings/reset" || fail "could not reset the fixture"; }

category_id() {
  curl -fsS "$API/hosts/$1/categories" | jq -er --arg url "$2" '.[] | select(.url == $url) | .id' \
    || fail "category $2 not listed for host $1"
}

wait_until_up() {
  local deadline=$((SECONDS + TIMEOUT))
  until curl -fsS --max-time 5 "$HEALTH" 2>/dev/null | jq -e '.status == "UP" and .components.db.status == "UP"' \
      >/dev/null 2>&1; do
    [ "$SECONDS" -lt "$deadline" ] || fail "application not UP (with db UP) within ${TIMEOUT}s"
    sleep 2
  done
}

snapshot_api() {
  local dir=$1 id snapshot
  mkdir -p "$dir"
  curl -fsS "$API/hosts" | jq -S . > "$dir/hosts.json"
  for host in "$ME_HOST" "$MM_HOST"; do
    curl -fsS "$API/hosts/$host/categories" | jq -S . > "$dir/categories-$host.json"
  done
  for id in "$ME_ID" "$ME_REAL_ID" "$MM_ID"; do
    curl -fsS "$API/categories/$id/filters" | jq -S . > "$dir/filters-$id.json"
    curl -fsS "$API/categories/$id/snapshots?size=100" | jq -S . > "$dir/snapshots-$id.json"
    for snapshot in $(jq -r '.items[].snapshotId' "$dir/snapshots-$id.json"); do
      curl -fsS "$API/categories/$id/snapshots/$snapshot/filters" | jq -S . > "$dir/snapshot-$id-$snapshot.json"
    done
  done
}

app_log() { dc logs --no-color app 2>&1; }

app_log_is_clean() {
  app_log > "$WORK/app.log"
  if grep -qE ' ERROR |Exception' "$WORK/app.log"; then
    grep -E ' ERROR |Exception' "$WORK/app.log" | head -5 >&2
    fail "the application log has ERROR or exception lines"
  fi
  ok "application log has no ERROR or exception lines"
}

cleanup() {
  local code=$?
  set +e
  if [ "$code" -ne 0 ]; then
    printf '\n--- last application log lines ---\n' >&2
    dc logs --no-color --tail 60 app >&2 2>/dev/null
  fi
  if [ "$KEEP" = "1" ]; then
    printf '\nSMOKE_KEEP=1: stack left running. Remove it with:\n  docker compose -p %s -f compose.yaml -f compose.demo.yaml down -v\n' "$PROJECT"
  else
    dc down -v --remove-orphans >/dev/null 2>&1 || printf 'WARNING: cleanup of project %s failed\n' "$PROJECT" >&2
  fi
  [ -z "$WORK" ] || rm -rf "$WORK"
  local where="project $PROJECT, ports $APP_PORT/$FIXTURE_PORT/$POSTGRES_PORT, db user $POSTGRES_USER"
  if [ "$code" -eq 0 ]; then
    printf '\nSMOKE TEST PASSED (%d checks, %ds; %s)\n' "$CHECKS" "$SECONDS" "$where"
  else
    printf '\nSMOKE TEST FAILED (exit %d after %d passed checks, %ds; %s)\n' "$code" "$CHECKS" "$SECONDS" "$where" >&2
  fi
  exit "$code"
}

section "1. Preconditions"
for tool in docker curl jq; do
  command -v "$tool" >/dev/null 2>&1 || { echo "[FAIL] required tool '$tool' is not installed" >&2; exit 2; }
done
docker compose version >/dev/null 2>&1 || { echo "[FAIL] the docker compose plugin is not available" >&2; exit 2; }
docker info >/dev/null 2>&1 || { echo "[FAIL] the Docker daemon is not reachable" >&2; exit 2; }
[ "$PROJECT" != "category-filter-collector" ] \
  || { echo "[FAIL] refusing to use the default project name: its volume holds real data" >&2; exit 2; }
for port in "$APP_PORT" "$FIXTURE_PORT" "$POSTGRES_PORT"; do
  case "$port" in
    '' | *[!0-9]*) echo "[FAIL] '$port' is not a port number (APP_PORT, FIXTURE_PORT, POSTGRES_PORT)" >&2; exit 2 ;;
  esac
  if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then
    echo "[FAIL] port $port on 127.0.0.1 is already in use; stop whatever listens there or choose other" \
      "APP_PORT/FIXTURE_PORT/POSTGRES_PORT values" >&2
    exit 2
  fi
done
echo "docker, compose, curl, jq present; ports $APP_PORT/$FIXTURE_PORT/$POSTGRES_PORT free; project '$PROJECT'"

WORK="$(mktemp -d "${TMPDIR:-/tmp}/cfc-smoke.XXXXXX")"
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
if [ -n "$(dc ps -aq 2>/dev/null)" ] || docker volume inspect "${PROJECT}_postgres-data" >/dev/null 2>&1; then
  echo "removing leftovers of an earlier run of project '$PROJECT'"
  dc down -v --remove-orphans >/dev/null 2>&1
fi

section "2. Startup and health"
if [ "$BUILD" = "1" ]; then
  echo "building images (the build log is shown only on failure)"
  dc build > "$WORK/build.log" 2>&1 || { tail -40 "$WORK/build.log" >&2; fail "image build failed"; }
fi
dc up -d > "$WORK/up.log" 2>&1 || { cat "$WORK/up.log" >&2; fail "docker compose up failed"; }
wait_until_up
expect GET "$HEALTH" 200
check '.status == "UP" and .components.db.status == "UP"' "/actuator/health is UP, db component UP"
app_log > "$WORK/app.log"
grep -q 'Successfully applied 1 migration to schema "public", now at version v1' "$WORK/app.log" \
  || fail "Flyway did not report applying V1 on the fresh database"
ok "Flyway applied V1 on the fresh database"
[ "$(dc exec -T postgres psql -U "$POSTGRES_USER" -d filtercollector -tAc \
  "select count(*) from flyway_schema_history where version = '1' and success")" = "1" ] \
  || fail "flyway_schema_history has no successful V1 row"
ok "flyway_schema_history holds V1 (success)"

section "3. Hosts and categories"
expect GET "$API/hosts" 200
check '. == [{"host":"mediaexpert-fixture","retailer":"mediaexpert","active":true,"categoryCount":2},
             {"host":"mediamarkt-fixture","retailer":"mediamarkt","active":true,"categoryCount":1}]' \
  "GET /hosts lists both fixture hosts, sorted, with category counts"
ME_ID=$(category_id "$ME_HOST" "$ME_EXAMPLE_URL")
ME_REAL_ID=$(category_id "$ME_HOST" "$ME_REAL_URL")
MM_ID=$(category_id "$MM_HOST" "$MM_URL")
expect GET "$API/hosts/$ME_HOST/categories" 200
check 'length == 2 and all(.[]; .active and .latestSnapshot == null and .lastScrape == null)' \
  "GET /hosts/$ME_HOST/categories: 2 active, never-scraped categories (ids $ME_ID, $ME_REAL_ID)"
expect GET "$API/categories/$ME_ID/filters" 404
check '.code == "NO_SUCCESSFUL_SNAPSHOT"' "filters before the first scrape: 404 NO_SUCCESSFUL_SNAPSHOT"

section "4. Assignment example, version 1"
scrape "$ME_ID"
check '.outcome == "SUCCESS" and .trigger == "MANUAL" and .filterCount == 2' "POST scrape: 201 SUCCESS, 2 filters"
V1_ID=$(jq -r .id "$WORK/body")
expect_location "$ME_ID" "$V1_ID"
V1_LOCATION=$(header Location)
expect GET "$API/categories/$ME_ID/filters" 200
check "$PROJECTION == \$expected" "latest filters: exact names, order, values and counts of the example" \
  --argjson expected "$EXPECTED_V1"
check 'all(.filters[]; .unit == null and .minValue == null and .maxValue == null) and .snapshotId == $id' \
  "LIST filters carry explicit null unit/min/max; snapshotId $V1_ID" --argjson id "$V1_ID"
cp "$WORK/body" "$WORK/v1.json"
expect GET "$BASE$V1_LOCATION" 200
jq -e --slurpfile v1 "$WORK/v1.json" '. == $v1[0]' "$WORK/body" >/dev/null || fail "Location target differs from latest"
ok "following the Location header returns the same document as the latest endpoint"

section "5. Changed data, version 2: a new snapshot, the old one unchanged"
fixture_override "$OVERRIDES/me-plyty-grzewcze-v2.json"
scrape "$ME_ID"
check '.outcome == "SUCCESS" and .filterCount == 2 and .id > $v1' "POST scrape after the change: new SUCCESS" \
  --argjson v1 "$V1_ID"
V2_ID=$(jq -r .id "$WORK/body")
expect_location "$ME_ID" "$V2_ID"
expect GET "$API/categories/$ME_ID/filters" 200
check "$PROJECTION == \$expected and .snapshotId == $V2_ID" "latest filters are version 2 (snapshot $V2_ID)" \
  --argjson expected "$EXPECTED_V2"
grep -q '"value":"Wysyłka w 24h","productCount":null' "$WORK/body" || fail "null count not serialised explicitly"
grep -q '"value":"Electrolux","productCount":0' "$WORK/body" || fail "zero count not serialised as 0"
ok "an unknown count is serialised as null and a zero count as 0"
cp "$WORK/body" "$WORK/v2.json"
expect GET "$API/categories/$ME_ID/snapshots" 200
check '.totalItems == 2 and [.items[].snapshotId] == [$v2, $v1]' "snapshot list: 2 snapshots, newest first" \
  --argjson v1 "$V1_ID" --argjson v2 "$V2_ID"
expect GET "$API/categories/$ME_ID/snapshots/$V1_ID/filters" 200
jq -e --slurpfile v1 "$WORK/v1.json" '. == $v1[0]' "$WORK/body" >/dev/null || fail "snapshot $V1_ID changed"
ok "snapshot $V1_ID is unchanged"

section "6. Failures keep the last good snapshot"
fixture_override "$OVERRIDES/me-plyty-grzewcze-broken.json"
scrape "$ME_ID"
check '.outcome == "UNRECOGNISED_STRUCTURE" and .filterCount == null' "broken page: 201 UNRECOGNISED_STRUCTURE"
BROKEN_ID=$(jq -r .id "$WORK/body")
[ -z "$(header Location)" ] || fail "a failed scrape must not set Location"
ok "no Location header for a failed attempt"
expect GET "$API/categories/$ME_ID/filters" 200
jq -e --slurpfile v2 "$WORK/v2.json" '. == $v2[0]' "$WORK/body" >/dev/null || fail "latest changed after a failure"
ok "latest filters are still version 2"
expect GET "$API/categories/$ME_ID/snapshots" 200
check '.totalItems == 2' "the failed attempt is not a snapshot"
expect GET "$API/hosts/$ME_HOST/categories" 200
check '.[] | select(.id == $id) | .lastScrape.id == $broken and .lastScrape.outcome == "UNRECOGNISED_STRUCTURE"
       and .latestSnapshot.snapshotId == $v2' "category listing: last attempt failed, latest snapshot is version 2" \
  --argjson id "$ME_ID" --argjson broken "$BROKEN_ID" --argjson v2 "$V2_ID"

fixture_override "$OVERRIDES/me-plyty-grzewcze-blocked.json"
scrape "$ME_ID"
check '.outcome == "BLOCKED" and .httpStatus == 403' "anti-bot challenge: 201 BLOCKED with HTTP 403"
expect GET "$API/categories/$ME_ID/filters" 200
jq -e --slurpfile v2 "$WORK/v2.json" '. == $v2[0]' "$WORK/body" >/dev/null || fail "latest changed after BLOCKED"
ok "latest filters are still version 2"
fixture_reset

section "7. Real captured fixtures"
scrape "$MM_ID"
check '.outcome == "SUCCESS" and .filterCount == 20' "MediaMarkt fixture: SUCCESS with 20 filters"
expect GET "$API/categories/$MM_ID/filters" 200
check '[.filters[].name] == $names' "MediaMarkt: 20 filter names in page order, TREE facet excluded" \
  --argjson names "$EXPECTED_MM_NAMES"
check '[.filters[].position] == [range(1; 21)]' "MediaMarkt: positions 1..20"
check '.filters[1] | .type == "RANGE" and .unit == "zł" and .minValue == 284 and .maxValue == 10899
       and .attributes == []' "MediaMarkt: Cena is RANGE 284..10899 zł without attributes"
check '.filters[2] | .name == "Marka" and (.attributes | length) == 33
       and .attributes[0:2] == [{"position":1,"value":"PHILIPS","productCount":40},
                                {"position":2,"value":"DE LONGHI","productCount":14}]' \
  "MediaMarkt: Marka has 33 values, PHILIPS 40 then DE LONGHI 14"

scrape "$ME_REAL_ID"
check '.outcome == "SUCCESS" and .filterCount == 20' "Media Expert real capture: SUCCESS with 20 filters"
expect GET "$API/categories/$ME_REAL_ID/filters" 200
check '[.filters[].name] == $names' "Media Expert real capture: 20 filter names in state order" \
  --argjson names "$EXPECTED_ME_REAL_NAMES"
check '(.filters[4].attributes | length) == 44 and .filters[4].attributes[0].value == "ELECTROLUX"
       and .filters[4].attributes[0].productCount == 80' "Media Expert real capture: MARKA has 44 values, ELECTROLUX 80 first"
check '.filters[12].attributes[0].value == "Stal nierdzewna"' "Media Expert real capture: value names are trimmed"

section "8. Error responses (RFC 9457 problem details with a code)"
while read -r method path status code detail; do
  expect "$method" "$API$path" "$status"
  [ "$(header Content-Type)" = "application/problem+json" ] || fail "$method $path: not application/problem+json"
  check '.status == ($s | tonumber) and .code == $c and ($d == "" or .detail == $d)' \
    "$method $path -> $status $code${detail:+, detail \"$detail\"}" --arg s "$status" --arg c "$code" --arg d "$detail"
done <<EOF
GET /hosts/unknown.example/categories 404 HOST_NOT_FOUND
GET /categories/999999/filters 404 CATEGORY_NOT_FOUND
GET /categories/999999/snapshots 404 CATEGORY_NOT_FOUND
POST /categories/999999/scrapes 404 CATEGORY_NOT_FOUND
GET /categories/$ME_ID/snapshots/999999/filters 404 SNAPSHOT_NOT_FOUND
GET /categories/$ME_ID/snapshots/$BROKEN_ID/filters 404 SNAPSHOT_NOT_FOUND
GET /categories/$MM_ID/snapshots/$V1_ID/filters 404 SNAPSHOT_NOT_FOUND
GET /categories/$ME_ID/snapshots?size=0 400 BAD_REQUEST size: must be greater than or equal to 1
GET /categories/$ME_ID/snapshots?size=101 400 BAD_REQUEST size: must be less than or equal to 100
GET /categories/$ME_ID/snapshots?page=-1 400 BAD_REQUEST page: must be greater than or equal to 0
GET /categories/$ME_ID/snapshots?page=abc 400 BAD_REQUEST
GET /categories/abc/filters 400 BAD_REQUEST
DELETE /categories/$ME_ID/filters 405 METHOD_NOT_ALLOWED
EOF

section "9. Overlapping scrapes of one category"
jq '.priority = 1 | .name = "smoke test: delayed page" | .response.fixedDelayMilliseconds = 4000' \
  "$ROOT/demo/wiremock/mappings/mm-ekspresy.json" > "$WORK/delayed.json"
fixture_override "$WORK/delayed.json"
curl -sS --max-time 60 -X POST -o "$WORK/first.json" -w '%{http_code}' "$API/categories/$MM_ID/scrapes" \
  > "$WORK/first.status" &
FIRST_PID=$!
sleep 1
expect POST "$API/categories/$MM_ID/scrapes" 409
check '.code == "SCRAPE_IN_PROGRESS"' "a second scrape while the first runs: 409 SCRAPE_IN_PROGRESS"
wait "$FIRST_PID" || fail "the first (delayed) scrape request failed"
[ "$(cat "$WORK/first.status")" = "201" ] && jq -e '.outcome == "SUCCESS"' "$WORK/first.json" >/dev/null \
  || fail "the first scrape did not finish with 201 SUCCESS"
ok "the first scrape finished with 201 SUCCESS"
fixture_reset
app_log_is_clean

section "10. Persistence across restarts"
snapshot_api "$WORK/before"
dc restart app >/dev/null 2>&1 || fail "docker compose restart app failed"
wait_until_up
snapshot_api "$WORK/after-restart"
diff -r "$WORK/before" "$WORK/after-restart" >&2 || fail "API responses differ after restarting the app container"
ok "after 'restart app' all hosts, categories, snapshots and filters are identical ($(ls "$WORK/before" | wc -l | tr -d ' ') documents)"
dc down >/dev/null 2>&1 || fail "docker compose down failed"
dc up -d >/dev/null 2>&1 || fail "docker compose up failed"
wait_until_up
snapshot_api "$WORK/after-down-up"
diff -r "$WORK/before" "$WORK/after-down-up" >&2 || fail "API responses differ after 'down' and 'up'"
ok "after 'down' (volume kept) and 'up' all documents are identical"
app_log > "$WORK/app.log"
grep -q 'Schema "public" is up to date' "$WORK/app.log" || fail "Flyway did not find the schema up to date"
ok "Flyway found the existing schema up to date"
app_log_is_clean
