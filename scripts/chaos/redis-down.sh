#!/usr/bin/env bash
# Chaos 4.4 - Redis (the rate limiter backend) goes away.
#
# Expectation (ADR-0002, "Redis недоступен - fail-open с локальным запасным
# лимитером"):
#   * requests keep being served (no 5xx, no total outage) while Redis is down;
#   * part of the traffic is still limited (local per-replica bucket, 429);
#   * exchange_rate_limit_redis_unavailable_total grows;
#   * after Redis is back the limiter returns to the Redis path and the
#     fallback counter stops growing.
#
# Environment (all optional unless noted):
#   EXCHANGE_URL                default http://localhost:8081
#   PROM_URL                    default http://localhost:9090
#   API_KEY                     REQUIRED - the player used for probes
#   TICKER                      default: first TRADING instrument
#   PROBE_SECONDS               default 20  (probe duration during the outage)
#   PROBE_INTERVAL_SECONDS      default 0.25 (≈4 rps, below the 10 rps limit)
#   BASELINE_PROBE_SECONDS      default 5
#   RECOVERY_PROBE_SECONDS      default 5
#   RECOVERY_STABLE_SECONDS     default 20  (window to prove the counter stopped)
#   LIMITER_BURST               default 30  (burst to prove Redis limiting is back)
#   ORDER_QTY                   default 1
#   ORDER_PRICE_MINOR           default 1
#   CONTAINER_EXCHANGE / CONTAINER_REDIS
#
# Note: probes create small resting LIMIT BUY orders (price ORDER_PRICE_MINOR);
# they stay in the book on purpose (visible in order book depth panels).
#
# Exit code: 0 - every check passed, 1 - at least one check failed.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

PROBE_SECONDS=${PROBE_SECONDS:-20}
PROBE_INTERVAL_SECONDS=${PROBE_INTERVAL_SECONDS:-0.25}
BASELINE_PROBE_SECONDS=${BASELINE_PROBE_SECONDS:-5}
RECOVERY_PROBE_SECONDS=${RECOVERY_PROBE_SECONDS:-5}
RECOVERY_STABLE_SECONDS=${RECOVERY_STABLE_SECONDS:-20}
LIMITER_BURST=${LIMITER_BURST:-30}
ORDER_QTY=${ORDER_QTY:-1}
ORDER_PRICE_MINOR=${ORDER_PRICE_MINOR:-1}
TICKER=${TICKER:-}

PROBE_OK=0
PROBE_LIMITED=0
PROBE_REJECTED=0
PROBE_FAILED=0

probe() {
    # probe LABEL SECONDS: sequential requests, classified by HTTP status.
    local label=$1 seconds=$2 deadline code
    PROBE_OK=0
    PROBE_LIMITED=0
    PROBE_REJECTED=0
    PROBE_FAILED=0
    log "probing for ${seconds}s (${label})"
    deadline=$((SECONDS + seconds))
    while [ "$SECONDS" -lt "$deadline" ]; do
        place_order "$API_KEY" BUY LIMIT "$ORDER_QTY" "$ORDER_PRICE_MINOR" \
            "$TICKER" "$(gen_id)"
        code=$HTTP_CODE
        case "$code" in
            200|201) PROBE_OK=$((PROBE_OK + 1)) ;;
            429) PROBE_LIMITED=$((PROBE_LIMITED + 1)) ;;
            000|5[0-9][0-9]) PROBE_FAILED=$((PROBE_FAILED + 1)) ;;
            *)
                PROBE_REJECTED=$((PROBE_REJECTED + 1))
                if [ "$PROBE_REJECTED" -le 2 ]; then
                    warn "probe request rejected: HTTP $code $(json_error_code)"
                fi
                ;;
        esac
        sleep "$PROBE_INTERVAL_SECONDS"
    done
    log "ok=$PROBE_OK limited=$PROBE_LIMITED rejected=$PROBE_REJECTED failed=$PROBE_FAILED"
}

burst() {
    # burst COUNT: fire COUNT requests as fast as possible, return the 429 count.
    local count=$1 i=0 limited=0
    while [ "$i" -lt "$count" ]; do
        place_order "$API_KEY" BUY LIMIT "$ORDER_QTY" "$ORDER_PRICE_MINOR" \
            "$TICKER" "$(gen_id)"
        [ "$HTTP_CODE" = "429" ] && limited=$((limited + 1))
        i=$((i + 1))
    done
    printf '%s' "$limited"
}

# --- preflight ------------------------------------------------------------
step 'Preflight'
need_cmd curl
need_cmd docker
need_env API_KEY
log "exchange=$EXCHANGE_URL redis_container=$CONTAINER_REDIS project=$(compose_project)"
wait_for_health 60
detect_prometheus
TICKER=$(resolve_ticker "$API_KEY")
log "ticker=$TICKER probe_interval=${PROBE_INTERVAL_SECONDS}s"

step 'Baseline (Redis running)'
ensure_container_running "$CONTAINER_REDIS"
wait_for_redis 120
probe 'baseline' "$BASELINE_PROBE_SECONDS"
expect_cmp "$PROBE_OK" '>' 0 'baseline requests are served'
expect_eq "$PROBE_FAILED" 0 'no 5xx/connection errors at baseline'

unavailable_before=$(metric_total exchange_rate_limit_redis_unavailable_total)
redis_limited_before=$(prom_query 'sum(exchange_rate_limited_total{source="redis"})')
log "exchange_rate_limit_redis_unavailable_total=$unavailable_before exchange_rate_limited_total{source=redis}=${redis_limited_before:-n/a}"

step "Stopping Redis for ${PROBE_SECONDS}s"
stop_container "$CONTAINER_REDIS"
probe 'redis down' "$PROBE_SECONDS"

step 'ADR-0002 fallback checks (Redis down)'
expect_eq "$PROBE_FAILED" 0 'no 5xx while Redis is down (fail-open, not fail-closed)'
expect_cmp "$PROBE_OK" '>' 0 'requests are still served by the local fallback limiter'
if [ "$PROBE_LIMITED" -gt 0 ]; then
    pass "local fallback limiter still rejects traffic ($PROBE_LIMITED x 429)"
else
    warn 'no 429 during the outage: local bucket was not exhausted (probe rps is below the limit)'
fi

step 'Fallback counter growth'
counter_seen=0
if [ -n "$unavailable_before" ]; then
    deadline=$((SECONDS + 60))
    while [ "$SECONDS" -lt "$deadline" ]; do
        current=$(metric_total exchange_rate_limit_redis_unavailable_total)
        if _num_ok "$current" '>' "$unavailable_before"; then
            counter_seen=1
            log "exchange_rate_limit_redis_unavailable_total=$current (was $unavailable_before)"
            break
        fi
        sleep 3
    done
fi
if [ -z "$unavailable_before" ]; then
    warn 'exchange_rate_limit_redis_unavailable_total is not exported - growth assertion SKIPPED'
elif [ "$counter_seen" = "1" ]; then
    pass 'exchange_rate_limit_redis_unavailable_total grows while Redis is down'
else
    fail 'exchange_rate_limit_redis_unavailable_total did not grow within 60s'
fi

step 'Starting Redis again'
docker start "$CONTAINER_REDIS" >/dev/null
wait_for_container "$CONTAINER_REDIS" 120
wait_for_redis 120
probe 'recovery' "$RECOVERY_PROBE_SECONDS"
expect_cmp "$PROBE_OK" '>' 0 'requests are served after Redis recovery'
expect_eq "$PROBE_FAILED" 0 'no 5xx/connection errors after recovery'

step 'Redis limiter is back in the request path'
limited=$(burst "$LIMITER_BURST")
log "burst of $LIMITER_BURST requests -> $limited x 429"
expect_cmp "$limited" '>' 0 'a burst above the limit is rejected with 429 after recovery'
if [ -n "$redis_limited_before" ]; then
    sleep 5
    redis_limited_after=$(prom_query 'sum(exchange_rate_limited_total{source="redis"})')
    log "exchange_rate_limited_total{source=redis}: before=$redis_limited_before after=${redis_limited_after:-n/a}"
    if [ -n "$redis_limited_after" ]; then
        expect_cmp "$redis_limited_after" '>' "$redis_limited_before" \
            'rejections are attributed to the Redis limiter again (source=redis)'
    fi
fi

step 'Fallback counter is stable after recovery'
unavailable_after_recovery=$(metric_total exchange_rate_limit_redis_unavailable_total)
sleep "$RECOVERY_STABLE_SECONDS"
unavailable_stable=$(metric_total exchange_rate_limit_redis_unavailable_total)
log "exchange_rate_limit_redis_unavailable_total: after_recovery=${unavailable_after_recovery:-n/a} +${RECOVERY_STABLE_SECONDS}s=${unavailable_stable:-n/a}"
if [ -n "$unavailable_after_recovery" ] && [ -n "$unavailable_stable" ]; then
    expect_eq "$unavailable_stable" "$unavailable_after_recovery" \
        'fallback decisions stopped growing after Redis recovery'
else
    warn 'fallback counter is not exported - stability assertion SKIPPED'
fi

chaos_finish
