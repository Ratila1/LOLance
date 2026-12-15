#!/usr/bin/env bash
# Shared helpers for the chaos scenarios in scripts/chaos.
#
# This file is meant to be sourced, not executed:
#   . "$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
#
# Assumptions: bash 4.4+, curl and docker on PATH. jq is optional and only used
# for exact JSON parsing (the reconcile diff in restart-mid-trading.sh needs it).
# Everything is configurable from the environment; the defaults match
# deploy/docker-compose.yml (container names) and services/exchange-service.

# --- endpoints, containers, secrets ---------------------------------------
: "${EXCHANGE_URL:=http://localhost:8081}"
: "${PROM_URL:=http://localhost:9090}"

: "${CONTAINER_EXCHANGE:=exchange-exchange}"
: "${CONTAINER_KAFKA:=kafka}"
: "${CONTAINER_REDIS:=redis}"
: "${CONTAINER_POSTGRES:=postgres}"

# Database inside CONTAINER_POSTGRES (used for the trade-sequence gap check).
: "${DB_USER:=exchange}"
: "${DB_NAME:=exchange}"

# Player credentials. API_KEY is the "player under test"; ADMIN_TOKEN is only
# needed to create extra players on the fly; INTERNAL_TOKEN is needed for
# /internal/reconcile/portfolios (value comes from deploy/docker-compose.yml).
: "${API_KEY:=}"
: "${ADMIN_TOKEN:=}"
: "${INTERNAL_TOKEN:=change-me-internal-token}"

: "${CURL_TIMEOUT:=15}"

# Prometheus availability is detected by wait_for_prometheus / detect_prometheus.
: "${PROM_AVAILABLE:=0}"

CHAOS_FAILURES=0

if [ -t 1 ]; then
    CHAOS_RED=$'\033[31m'
    CHAOS_GREEN=$'\033[32m'
    CHAOS_YELLOW=$'\033[33m'
    CHAOS_RESET=$'\033[0m'
else
    CHAOS_RED=""
    CHAOS_GREEN=""
    CHAOS_YELLOW=""
    CHAOS_RESET=""
fi

# --- logging --------------------------------------------------------------
ts() { date -u '+%Y-%m-%dT%H:%M:%SZ'; }

log() { printf '[%s] %s\n' "$(ts)" "$*"; }

step() {
    printf '\n[%s] ===== %s =====\n' "$(ts)" "$*"
}

warn() { printf '[%s] WARN: %s\n' "$(ts)" "$*" >&2; }

pass() { printf '%s[%s] PASS: %s%s\n' "$CHAOS_GREEN" "$(ts)" "$*" "$CHAOS_RESET"; }

fail() {
    CHAOS_FAILURES=$((CHAOS_FAILURES + 1))
    printf '%s[%s] FAIL: %s%s\n' "$CHAOS_RED" "$(ts)" "$*" "$CHAOS_RESET" >&2
}

die() {
    printf '%s[%s] ERROR: %s%s\n' "$CHAOS_RED" "$(ts)" "$*" "$CHAOS_RESET" >&2
    exit 1
}

# Final exit code of every scenario: non-zero when at least one check failed.
chaos_finish() {
    printf '\n'
    if [ "$CHAOS_FAILURES" -gt 0 ]; then
        printf '%s[%s] RESULT: FAIL (%s failed check(s))%s\n' \
            "$CHAOS_RED" "$(ts)" "$CHAOS_FAILURES" "$CHAOS_RESET"
        exit 1
    fi
    printf '%s[%s] RESULT: PASS (all checks succeeded)%s\n' \
        "$CHAOS_GREEN" "$(ts)" "$CHAOS_RESET"
    exit 0
}

# --- assertions -----------------------------------------------------------
_num_ok() {
    # _num_ok VALUE EXPECTED OP
    awk -v a="$1" -v b="$3" -v op="$2" 'BEGIN {
        if (op == ">=") exit !(a + 0 >= b + 0);
        if (op == ">")  exit !(a + 0 >  b + 0);
        if (op == "<=") exit !(a + 0 <= b + 0);
        if (op == "<")  exit !(a + 0 <  b + 0);
        if (op == "==") exit !(a + 0 == b + 0);
        exit 1;
    }'
}

expect_eq() {
    # expect_eq ACTUAL EXPECTED DESCRIPTION
    if [ "$1" = "$2" ]; then
        pass "$3 (got: $1)"
    else
        fail "$3 (expected: $2, got: ${1:-<empty>})"
    fi
}

expect_cmp() {
    # expect_cmp ACTUAL OP EXPECTED DESCRIPTION
    if [ -z "$1" ]; then
        fail "$4 (no value returned, cannot compare with $2 $3)"
        return 0
    fi
    if _num_ok "$1" "$2" "$3"; then
        pass "$4 ($1 $2 $3)"
    else
        fail "$4 ($1 is not $2 $3)"
    fi
}

# --- preconditions --------------------------------------------------------
need_cmd() {
    command -v "$1" >/dev/null 2>&1 || die "required command not found: $1"
}

need_env() {
    local name=$1 value
    value=${!name:-}
    [ -n "$value" ] || die "required environment variable is empty: $name"
}

has_jq() { command -v jq >/dev/null 2>&1; }

gen_id() {
    if command -v uuidgen >/dev/null 2>&1; then
        uuidgen | tr '[:upper:]' '[:lower:]'
    elif [ -r /proc/sys/kernel/random/uuid ]; then
        cat /proc/sys/kernel/random/uuid
    else
        printf 'chaos-%s-%s%s' "$(date -u +%s)" "$$" "$RANDOM"
    fi
}

# --- HTTP against exchange ------------------------------------------------
# http_call METHOD PATH [curl args...] -> sets HTTP_CODE and HTTP_BODY.
http_call() {
    local method=$1 path=$2 raw code body
    shift 2
    HTTP_CODE="000"
    HTTP_BODY=""
    raw=$(curl -sS --max-time "$CURL_TIMEOUT" -X "$method" \
        "${EXCHANGE_URL%/}${path}" -w $'\n%{http_code}' "$@" 2>/dev/null) || return 0
    code=${raw##*$'\n'}
    if [ "$code" = "$raw" ]; then
        body=""
    else
        body=${raw%$'\n'*}
    fi
    HTTP_CODE=$code
    HTTP_BODY=$body
}

# json_field FIELD [JSON] -> value of a top-level string/number field.
# Uses jq when present (exact) and a sed fallback otherwise (first match).
json_field() {
    local field=$1 json=${2:-$HTTP_BODY} value
    if has_jq; then
        value=$(printf '%s' "$json" | jq -r ".${field} // empty" 2>/dev/null || true)
    else
        value=$(printf '%s' "$json" |
            sed -n "s/.*\"${field}\":\"\([^\"]*\)\".*/\1/p" | head -n 1)
        if [ -z "$value" ]; then
            value=$(printf '%s' "$json" |
                sed -n "s/.*\"${field}\":\([0-9.-]*\).*/\1/p" | head -n 1)
        fi
    fi
    printf '%s' "$value"
}

# json_error_code [JSON] -> RFC 9457 "code" member of the problem body.
json_error_code() { json_field code "${1:-$HTTP_BODY}"; }

place_order() {
    # place_order API_KEY SIDE TYPE QUANTITY PRICE_MINOR_OR_EMPTY TICKER IDEMPOTENCY_KEY
    local key=$1 side=$2 type=$3 qty=$4 price=$5 ticker=$6 idem=$7 payload
    if [ -n "$price" ]; then
        payload=$(printf '{"ticker":"%s","side":"%s","type":"%s","quantity":%s,"priceMinor":%s}' \
            "$ticker" "$side" "$type" "$qty" "$price")
    else
        payload=$(printf '{"ticker":"%s","side":"%s","type":"%s","quantity":%s}' \
            "$ticker" "$side" "$type" "$qty")
    fi
    http_call POST /api/orders \
        -H 'Content-Type: application/json' \
        -H "X-API-Key: $key" \
        -H "Idempotency-Key: $idem" \
        -d "$payload"
}

api_get() {
    # api_get PATH [API_KEY]: authenticated GET (falls back to no key).
    local path=$1 key=${2:-${API_KEY:-}}
    if [ -n "$key" ]; then
        http_call GET "$path" -H "X-API-Key: $key"
    else
        http_call GET "$path"
    fi
}

cancel_order() {
    # cancel_order API_KEY ORDER_ID
    http_call DELETE "/api/orders/$2" -H "X-API-Key: $1"
}

create_player() {
    # create_player DISPLAY_NAME [KIND] -> 201 + JSON body on success
    local name=$1 kind=${2:-PLAYER}
    [ -n "$ADMIN_TOKEN" ] || die 'ADMIN_TOKEN is required to create players'
    http_call POST /admin/players \
        -H 'Content-Type: application/json' \
        -H "X-Admin-Token: $ADMIN_TOKEN" \
        -d "$(printf '{"displayName":"%s","kind":"%s"}' "$name" "$kind")"
    [ "$HTTP_CODE" = "201" ]
}

# collect_keys WANT [NAME_PREFIX] -> one API key per line.
# Uses API_KEY first; extra players are created via /admin/players when
# ADMIN_TOKEN is set. When there are not enough keys the first one is repeated
# (same rate-limit subject - acceptable for low-volume traffic loops).
collect_keys() {
    local want=${1:-1} prefix=${2:-chaos}
    local -a keys=()
    if [ -n "${API_KEY:-}" ]; then
        keys[0]="$API_KEY"
    fi
    while [ "${#keys[@]}" -lt "$want" ]; do
        if [ -z "${ADMIN_TOKEN:-}" ]; then
            break
        fi
        local name="${prefix}-$(date -u +%s)-${#keys[@]}"
        if create_player "$name" PLAYER; then
            keys[${#keys[@]}]=$(json_field apiKey)
            log "created player $name ($(json_field playerId))"
        else
            warn "POST /admin/players failed (HTTP $HTTP_CODE: $(json_error_code)); reusing existing key"
            break
        fi
    done
    [ "${#keys[@]}" -gt 0 ] || return 1
    while [ "${#keys[@]}" -lt "$want" ]; do
        keys[${#keys[@]}]="${keys[0]}"
    done
    printf '%s\n' "${keys[@]}"
}

resolve_ticker() {
    # resolve_ticker [API_KEY]: $TICKER when set, otherwise the first TRADING
    # instrument from GET /api/instruments.
    local key=${1:-${API_KEY:-}} ticker
    if [ -n "${TICKER:-}" ]; then
        printf '%s' "$TICKER"
        return 0
    fi
    if [ -n "$key" ]; then
        http_call GET /api/instruments -H "X-API-Key: $key"
    else
        http_call GET /api/instruments
    fi
    [ "$HTTP_CODE" = "200" ] || die \
        "GET /api/instruments returned HTTP $HTTP_CODE; set TICKER=<ticker> explicitly"
    if has_jq; then
        ticker=$(printf '%s' "$HTTP_BODY" |
            jq -r '[.[] | select(.status == "TRADING")][0].ticker // empty' 2>/dev/null || true)
    else
        ticker=$(printf '%s' "$HTTP_BODY" |
            sed -n 's/.*"ticker":"\([A-Z0-9]\{2,8\}\)".*/\1/p' | head -n 1)
    fi
    [ -n "$ticker" ] || die \
        'no TRADING instrument found: list a meme first or set TICKER=<ticker>'
    printf '%s' "$ticker"
}

# --- docker ---------------------------------------------------------------
container_state() {
    docker inspect -f '{{.State.Status}}' "$1" 2>/dev/null || printf 'missing'
}

container_exists() { docker inspect "$1" >/dev/null 2>&1; }

container_running() { [ "$(container_state "$1")" = "running" ]; }

# Compose project that owns the stack (used in error hints and as a fallback
# when a container name is overridden).
compose_project() {
    local container=${1:-$CONTAINER_EXCHANGE} project=""
    if [ -n "${COMPOSE_PROJECT_NAME:-}" ]; then
        printf '%s' "$COMPOSE_PROJECT_NAME"
        return 0
    fi
    project=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' \
        "$container" 2>/dev/null || true)
    [ -n "$project" ] || project="deploy"
    printf '%s' "$project"
}

wait_for_container() {
    # wait_for_container NAME [TIMEOUT_SECONDS]
    local name=$1 timeout=${2:-120} start=$SECONDS
    while :; do
        if container_running "$name"; then
            log "container $name is running"
            return 0
        fi
        if [ $((SECONDS - start)) -ge "$timeout" ]; then
            die "container $name did not start within ${timeout}s (project $(compose_project "$name"))"
        fi
        sleep 2
    done
}

ensure_container_running() {
    # ensure_container_running NAME: bring the container to the "running"
    # baseline before a scenario so the run is repeatable.
    local name=$1
    container_exists "$name" || die \
        "docker container '$name' not found; start the stack (deploy/) or override CONTAINER_* variables"
    if container_running "$name"; then
        log "container $name already running"
        return 0
    fi
    log "starting container $name (baseline)"
    docker start "$name" >/dev/null
    wait_for_container "$name" 120
}

stop_container() {
    # stop_container NAME: idempotent (a stopped container is fine).
    local name=$1
    if ! container_running "$name"; then
        warn "container $name is already stopped"
        return 0
    fi
    log "stopping container $name"
    docker stop "$name" >/dev/null
    if container_running "$name"; then
        die "container $name is still running after docker stop"
    fi
    log "container $name stopped"
}

kafka_ready() {
    # Try the usual broker script locations, then a plain TCP probe.
    if docker exec "$CONTAINER_KAFKA" sh -c \
        'command -v kafka-broker-api-versions.sh >/dev/null 2>&1 && kafka-broker-api-versions.sh --bootstrap-server localhost:9092 >/dev/null 2>&1' \
        >/dev/null 2>&1; then
        return 0
    fi
    if docker exec "$CONTAINER_KAFKA" /opt/kafka/bin/kafka-broker-api-versions.sh \
        --bootstrap-server localhost:9092 >/dev/null 2>&1; then
        return 0
    fi
    if docker exec "$CONTAINER_KAFKA" bash -c 'exec 3<>/dev/tcp/127.0.0.1/9092' \
        >/dev/null 2>&1; then
        return 0
    fi
    return 1
}

wait_for_kafka() {
    # wait_for_kafka [TIMEOUT_SECONDS]
    local timeout=${1:-120} start=$SECONDS
    log "waiting for Kafka in container $CONTAINER_KAFKA (up to ${timeout}s)"
    while :; do
        if kafka_ready; then
            log "Kafka broker accepts client connections"
            return 0
        fi
        if [ $((SECONDS - start)) -ge "$timeout" ]; then
            warn "Kafka readiness was not confirmed in ${timeout}s; continuing (broker may still be catching up)"
            return 0
        fi
        sleep 3
    done
}

wait_for_redis() {
    # wait_for_redis [TIMEOUT_SECONDS]
    local timeout=${1:-120} start=$SECONDS
    log "waiting for Redis in container $CONTAINER_REDIS (up to ${timeout}s)"
    while :; do
        if docker exec "$CONTAINER_REDIS" redis-cli ping 2>/dev/null | grep -q PONG; then
            log "Redis replies PONG"
            return 0
        fi
        if [ $((SECONDS - start)) -ge "$timeout" ]; then
            die "Redis did not become ready within ${timeout}s"
        fi
        sleep 2
    done
}

# --- health of the exchange itself ---------------------------------------
wait_for_health() {
    # wait_for_health [TIMEOUT_SECONDS]
    local timeout=${1:-180} start=$SECONDS code
    log "waiting for ${EXCHANGE_URL%/}/actuator/health (up to ${timeout}s)"
    while :; do
        code=$(curl -sS -o /dev/null -w '%{http_code}' --max-time 5 \
            "${EXCHANGE_URL%/}/actuator/health" 2>/dev/null || true)
        if [ "$code" = "200" ]; then
            log "exchange health endpoint is UP"
            return 0
        fi
        if [ $((SECONDS - start)) -ge "$timeout" ]; then
            die "exchange did not become healthy within ${timeout}s (last HTTP ${code:-none})"
        fi
        sleep 2
    done
}

# --- Prometheus -----------------------------------------------------------
prom_available() {
    curl -fsS --max-time 5 "${PROM_URL%/}/-/ready" >/dev/null 2>&1
}

detect_prometheus() {
    # Sets PROM_AVAILABLE=1/0; never dies (scripts degrade to the actuator).
    if prom_available; then
        PROM_AVAILABLE=1
        log "Prometheus is available at $PROM_URL"
        return 0
    fi
    PROM_AVAILABLE=0
    warn "Prometheus is not reachable at $PROM_URL; falling back to /actuator/prometheus"
}

wait_for_prometheus() {
    # wait_for_prometheus [TIMEOUT_SECONDS]: dies when Prometheus never appears.
    local timeout=${1:-60} start=$SECONDS
    log "waiting for Prometheus at $PROM_URL (up to ${timeout}s)"
    while :; do
        if prom_available; then
            PROM_AVAILABLE=1
            log "Prometheus is ready"
            return 0
        fi
        if [ $((SECONDS - start)) -ge "$timeout" ]; then
            die "Prometheus is not reachable at $PROM_URL (start the observability stack)"
        fi
        sleep 2
    done
}

prom_query() {
    # prom_query PROMQL -> first sample value (empty string when absent)
    local query=$1 response value
    response=$(curl -sS --max-time "$CURL_TIMEOUT" -G "${PROM_URL%/}/api/v1/query" \
        --data-urlencode "query=$query" 2>/dev/null) || return 0
    if has_jq; then
        value=$(printf '%s' "$response" |
            jq -r '.data.result[0].value[1] // empty' 2>/dev/null || true)
    else
        # Fallback without jq: last member of the "value":["ts","v"] pair.
        value=$(printf '%s' "$response" |
            sed -n 's/.*"value":\[[0-9.eE+-]*,"\([^"]*\)".*/\1/p' | head -n 1)
    fi
    printf '%s' "$value"
}

actuator_scrape() {
    curl -sS --max-time "$CURL_TIMEOUT" "${EXCHANGE_URL%/}/actuator/prometheus" 2>/dev/null
}

actuator_metric() {
    # actuator_metric NAME -> value of the first matching sample (no PromQL).
    local name=$1
    actuator_scrape | awk -v n="$name" '
        $1 ~ ("^" n "(\\{|$)") {
            if ($NF != "") value = $NF;
            found = 1;
            exit;
        }
        END { if (found) print value }'
}

metric_total() {
    # metric_total NAME -> current counter value; 0 when the metric is absent.
    local name=$1 value=""
    if [ "$PROM_AVAILABLE" = "1" ]; then
        value=$(prom_query "sum($name)")
    fi
    [ -n "$value" ] || value=$(actuator_metric "$name")
    printf '%s' "${value:-0}"
}

# --- exchange metrics used by the scenarios ------------------------------
outbox_pending() {
    local value=""
    if [ "$PROM_AVAILABLE" = "1" ]; then
        value=$(prom_query 'sum(exchange_outbox_pending)')
    fi
    [ -n "$value" ] || value=$(actuator_metric exchange_outbox_pending)
    printf '%s' "$value"
}

outbox_lag() {
    local value=""
    if [ "$PROM_AVAILABLE" = "1" ]; then
        value=$(prom_query 'max(exchange_outbox_publish_lag_seconds)')
    fi
    [ -n "$value" ] || value=$(actuator_metric exchange_outbox_publish_lag_seconds)
    printf '%s' "$value"
}

metric_present() {
    # metric_present METRIC_NAME -> 0 when the metric has at least one series.
    local name=$1 value=""
    if [ "$PROM_AVAILABLE" = "1" ]; then
        value=$(prom_query "count($name)")
    fi
    [ -n "$value" ] || value=$(actuator_metric "$name")
    [ -n "$value" ] && [ "$value" != "0" ]
}

wait_for_outbox_drain() {
    # wait_for_outbox_drain [TIMEOUT_SECONDS]: waits until pending == 0.
    local timeout=${1:-180} start=$SECONDS pending lag
    log "waiting for exchange_outbox_pending to return to 0 (up to ${timeout}s)"
    while :; do
        pending=$(outbox_pending)
        lag=$(outbox_lag)
        log "outbox pending=${pending:-<none>} lag_seconds=${lag:-n/a}"
        if [ "$pending" = "0" ]; then
            return 0
        fi
        if [ $((SECONDS - start)) -ge "$timeout" ]; then
            return 1
        fi
        sleep 3
    done
}

# --- direct PostgreSQL checks (optional) ---------------------------------
psql_scalar() {
    # psql_scalar SQL -> single scalar or empty string when psql is unavailable.
    docker exec "$CONTAINER_POSTGRES" psql -U "$DB_USER" -d "$DB_NAME" -tAc "$1" \
        2>/dev/null | tr -d '[:space:]'
}

postgres_reachable() {
    docker exec "$CONTAINER_POSTGRES" psql -U "$DB_USER" -d "$DB_NAME" -tAc 'select 1' \
        >/dev/null 2>&1
}

trade_sequence_gaps() {
    # Number of gaps in trades.sequence per ticker (0 == gapless sequence).
    psql_scalar "SELECT count(*) FROM (
        SELECT ticker, sequence,
               lag(sequence) OVER (PARTITION BY ticker ORDER BY sequence) AS prev
        FROM trades
    ) t WHERE prev IS NOT NULL AND sequence <> prev + 1;"
}

trade_count() {
    psql_scalar 'SELECT count(*) FROM trades;'
}
