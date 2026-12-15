#!/usr/bin/env bash
# Chaos 4.1 - Kafka is down for N seconds while orders keep coming in.
#
# Scenario:
#   1. Stop the Kafka container (CONTAINER_KAFKA, default "kafka").
#   2. Generate order traffic through the public API for KAFKA_DOWN_SECONDS.
#      Orders must still be accepted (they live in PostgreSQL + outbox).
#   3. Poll exchange_outbox_pending / exchange_outbox_publish_lag_seconds
#      (Prometheus when available, otherwise /actuator/prometheus).
#   4. Start Kafka again and wait until the outbox drains back to 0.
#   5. Check that trades.sequence has no gaps (when psql in CONTAINER_POSTGRES
#      is reachable).
#
# Environment (all optional unless noted):
#   EXCHANGE_URL                default http://localhost:8081
#   PROM_URL                    default http://localhost:9090
#   API_KEY                     REQUIRED - X-API-Key of a player with funds
#   ADMIN_TOKEN                 optional - allows creating PLAYER_COUNT-1 extra players
#   PLAYER_COUNT                default 1 (extra players need ADMIN_TOKEN)
#   TICKER                      default: first TRADING instrument from /api/instruments
#   KAFKA_DOWN_SECONDS          default 120
#   ORDER_INTERVAL_SECONDS      default 0.2
#   ORDER_QTY                   default 1
#   ORDER_PRICE_MINOR           default 100 (LIMIT BUY far below the book)
#   POLL_INTERVAL_SECONDS       default 5
#   KAFKA_READY_TIMEOUT_SECONDS default 120
#   KAFKA_DRAIN_TIMEOUT_SECONDS default 180
#   CONTAINER_EXCHANGE / CONTAINER_KAFKA / CONTAINER_POSTGRES
#
# Exit code: 0 - every check passed, 1 - at least one check failed.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

KAFKA_DOWN_SECONDS=${KAFKA_DOWN_SECONDS:-120}
ORDER_INTERVAL_SECONDS=${ORDER_INTERVAL_SECONDS:-0.2}
ORDER_QTY=${ORDER_QTY:-1}
ORDER_PRICE_MINOR=${ORDER_PRICE_MINOR:-100}
POLL_INTERVAL_SECONDS=${POLL_INTERVAL_SECONDS:-5}
KAFKA_READY_TIMEOUT_SECONDS=${KAFKA_READY_TIMEOUT_SECONDS:-120}
KAFKA_DRAIN_TIMEOUT_SECONDS=${KAFKA_DRAIN_TIMEOUT_SECONDS:-180}
PLAYER_COUNT=${PLAYER_COUNT:-1}
TICKER=${TICKER:-}

step 'Preflight'
need_cmd curl
need_cmd docker
need_cmd awk
need_env API_KEY
log "exchange=$EXCHANGE_URL prometheus=$PROM_URL kafka_container=$CONTAINER_KAFKA project=$(compose_project)"
wait_for_health 60
detect_prometheus

step 'Prepare players and ticker'
mapfile -t KEYS < <(collect_keys "$PLAYER_COUNT" 'chaos-kafka-down')
[ "${#KEYS[@]}" -ge 1 ] || die 'no API keys available: set API_KEY (and ADMIN_TOKEN to create more players)'
if [ "${#KEYS[@]}" -lt "$PLAYER_COUNT" ]; then
    warn "only ${#KEYS[@]} key(s) for PLAYER_COUNT=$PLAYER_COUNT (set ADMIN_TOKEN to create more players); repeating the key"
fi
TICKER=$(resolve_ticker "${KEYS[0]}")
log "ticker=$TICKER players=${#KEYS[@]}"

step 'Baseline (Kafka running)'
ensure_container_running "$CONTAINER_KAFKA"
wait_for_kafka "$KAFKA_READY_TIMEOUT_SECONDS"
pending_before=$(outbox_pending)
lag_before=$(outbox_lag)
log "outbox pending=$pending_before lag_seconds=${lag_before:-n/a}"

step "Stopping Kafka for ${KAFKA_DOWN_SECONDS}s and generating order traffic"
stop_container "$CONTAINER_KAFKA"

accepted=0
rejected=0
max_pending=0
max_lag=0
next_poll=$SECONDS
deadline=$((SECONDS + KAFKA_DOWN_SECONDS))
poll_count=0

while [ "$SECONDS" -lt "$deadline" ]; do
    key=${KEYS[$((accepted % ${#KEYS[@]}))]}
    place_order "$key" BUY LIMIT "$ORDER_QTY" "$ORDER_PRICE_MINOR" "$TICKER" "$(gen_id)"
    case "$HTTP_CODE" in
        200|201) accepted=$((accepted + 1)) ;;
        *)
            rejected=$((rejected + 1))
            if [ "$rejected" -le 3 ]; then
                warn "order rejected: HTTP $HTTP_CODE $(json_error_code)"
            fi
            ;;
    esac

    if [ "$SECONDS" -ge "$next_poll" ]; then
        pending=$(outbox_pending)
        lag=$(outbox_lag)
        poll_count=$((poll_count + 1))
        log "t+$((KAFKA_DOWN_SECONDS - (deadline - SECONDS)))s accepted=$accepted rejected=$rejected outbox_pending=${pending:-n/a} lag_seconds=${lag:-n/a}"
        if [ -n "$pending" ] && _num_ok "$pending" "$max_pending" '>'; then max_pending=$pending; fi
        if [ -n "$lag" ] && _num_ok "$lag" "$max_lag" '>'; then max_lag=$lag; fi
        next_poll=$((SECONDS + POLL_INTERVAL_SECONDS))
    fi

    sleep "$ORDER_INTERVAL_SECONDS"
done

# One final poll after the traffic loop so a short outage still records a sample.
pending=$(outbox_pending)
lag=$(outbox_lag)
if [ -n "$pending" ] && _num_ok "$pending" "$max_pending" '>'; then max_pending=$pending; fi
if [ -n "$lag" ] && _num_ok "$lag" "$max_lag" '>'; then max_lag=$lag; fi

step 'Outage summary'
log "orders accepted=$accepted rejected=$rejected polls=$poll_count"
log "max outbox_pending=$max_pending max lag_seconds=${max_lag:-n/a} (baseline pending=${pending_before:-n/a}, lag=${lag_before:-n/a})"

expect_cmp "$accepted" '>' 0 'orders are still accepted while Kafka is down'
if [ -z "$pending_before" ] && [ -z "$pending" ]; then
    fail 'exchange_outbox_pending metric is not available (check /actuator/prometheus)'
else
    expect_cmp "$max_pending" '>' 0 'outbox accumulates while Kafka is down (exchange_outbox_pending > 0)'
fi
if [ -n "$lag" ]; then
    expect_cmp "$max_lag" '>' 0 'outbox publish lag grows while Kafka is down (exchange_outbox_publish_lag_seconds > 0)'
else
    warn 'exchange_outbox_publish_lag_seconds is not exported yet (EXCHANGE_TODO 2.1) - lag assertion SKIPPED'
fi

step 'Starting Kafka again'
docker start "$CONTAINER_KAFKA" >/dev/null
wait_for_container "$CONTAINER_KAFKA" 120
wait_for_kafka "$KAFKA_READY_TIMEOUT_SECONDS"

step 'Draining the outbox'
if wait_for_outbox_drain "$KAFKA_DRAIN_TIMEOUT_SECONDS"; then
    pass "outbox drained within ${KAFKA_DRAIN_TIMEOUT_SECONDS}s"
else
    fail "outbox did not drain within ${KAFKA_DRAIN_TIMEOUT_SECONDS}s"
fi

pending_after=$(outbox_pending)
lag_after=$(outbox_lag)
expect_eq "$pending_after" 0 'exchange_outbox_pending is back to 0'
if [ -n "$lag_after" ]; then
    expect_cmp "$lag_after" '<=' 30 'outbox publish lag after drain is <= 30s'
else
    warn 'exchange_outbox_publish_lag_seconds is not exported yet (EXCHANGE_TODO 2.1) - post-drain lag assertion SKIPPED'
fi

success_total=$(metric_total exchange_outbox_publish_success_total)
failure_total=$(metric_total exchange_outbox_publish_failure_total)
dlt_total=$(metric_total exchange_outbox_dlt_total)
log "outbox publish success_total=$success_total failure_total=$failure_total dlt_total=$dlt_total"
if [ -n "$dlt_total" ] && _num_ok "$dlt_total" '>' 0; then
    warn "exchange_outbox_dlt_total=$dlt_total - messages went to DLT during/after the outage, inspect <topic>.DLT"
fi

step 'Trade sequence continuity (PostgreSQL)'
if postgres_reachable; then
    gaps=$(trade_sequence_gaps)
    trades=$(trade_count)
    log "trades=$trades sequence_gaps=${gaps:-?}"
    expect_eq "$gaps" 0 'trades.sequence has no gaps per ticker'
else
    warn "psql is not reachable in container $CONTAINER_POSTGRES as $DB_USER@$DB_NAME - sequence gap check SKIPPED"
fi

chaos_finish
