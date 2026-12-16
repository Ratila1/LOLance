#!/usr/bin/env bash
# Chaos 4.3 - a bot floods the exchange with ~1000 requests/second.
#
# Expectation (ADR-0002 + spec 7.3):
#   * the per-key rate limiter rejects the flood with 429,
#   * every 429 carries a Retry-After header,
#   * matching latency stays sane: p99 of exchange_match_duration_seconds
#     below P99_MAX_SECONDS (default 0.5s).
#
# The load generator is a paced parallel curl loop: WAVE_SIZE requests every
# WAVE_SLEEP seconds with CONCURRENCY requests in flight. Process spawn is the
# bottleneck on Windows/Git Bash - the script reports the achieved rps and
# warns when it is far below the target. Run it on Linux/WSL for a true 1000rps.
#
# Environment (all optional unless noted):
#   EXCHANGE_URL       default http://localhost:8081
#   PROM_URL           default http://localhost:9090 (needed for the p99 check)
#   API_KEY            REQUIRED - the bot's key (one subject, so it gets limited)
#   TICKER             default: first TRADING instrument
#   RPS                default 1000
#   FLOOD_SECONDS      default 30
#   CONCURRENCY        default 100 (parallel curl processes)
#   WAVE_SIZE          default RPS/10
#   WAVE_SLEEP         default 0.1 (or 1/RPS when RPS < 10)
#   FLOOD_PRICE_MINOR  default 1   (LIMIT BUY price, keeps funds usage tiny)
#   FLOOD_QUANTITY     default 1
#   P99_MAX_SECONDS    default 0.5
#   P99_WINDOW_SECONDS default FLOOD_SECONDS + 30
#
# Exit code: 0 - every check passed, 1 - at least one check failed.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

RPS=${RPS:-1000}
FLOOD_SECONDS=${FLOOD_SECONDS:-30}
CONCURRENCY=${CONCURRENCY:-100}
WAVE_SIZE=${WAVE_SIZE:-$((RPS / 10))}
FLOOD_PRICE_MINOR=${FLOOD_PRICE_MINOR:-1}
FLOOD_QUANTITY=${FLOOD_QUANTITY:-1}
P99_MAX_SECONDS=${P99_MAX_SECONDS:-0.5}
P99_WINDOW_SECONDS=${P99_WINDOW_SECONDS:-$((FLOOD_SECONDS + 30))}
TICKER=${TICKER:-}

if [ "$WAVE_SIZE" -lt 1 ]; then
    WAVE_SIZE=1
fi
if [ -z "${WAVE_SLEEP:-}" ]; then
    WAVE_SLEEP=$(awk -v r="$RPS" 'BEGIN { if (r >= 10) print "0.1"; else printf "%.3f", 1 / r }')
fi

WORK_DIR=$(mktemp -d)
cleanup() { rm -rf "$WORK_DIR"; }
trap cleanup EXIT
RESULTS="$WORK_DIR/results.txt"
WORKER="$WORK_DIR/worker.sh"
: > "$RESULTS"

step 'Preflight'
need_cmd curl
need_cmd awk
need_cmd xargs
need_env API_KEY
[ "$RPS" -gt 0 ] || die "RPS must be positive (got: $RPS)"
wait_for_health 60
detect_prometheus
if [ "$PROM_AVAILABLE" != "1" ]; then
    warn 'Prometheus is unavailable: the p99 assertion will be SKIPPED (start deploy/docker-compose.observability.yml)'
fi
TICKER=$(resolve_ticker "$API_KEY")
log "target=${EXCHANGE_URL%/} ticker=$TICKER rps=$RPS seconds=$FLOOD_SECONDS concurrency=$CONCURRENCY"
log "wave_size=$WAVE_SIZE wave_sleep=${WAVE_SLEEP}s p99_max=${P99_MAX_SECONDS}s window=${P99_WINDOW_SECONDS}s"

FLOOD_RUN_ID=$(gen_id)
FLOOD_PAYLOAD=$(printf '{"ticker":"%s","side":"BUY","type":"LIMIT","quantity":%s,"priceMinor":%s}' \
    "$TICKER" "$FLOOD_QUANTITY" "$FLOOD_PRICE_MINOR")

# One request = one line "<http_code> <retry_after>". Kept as a separate file so
# the parallel workers do not have to parse this script.
cat > "$WORKER" <<'WORKER_EOF'
#!/usr/bin/env bash
# Usage: worker.sh REQUEST_INDEX  (config comes from exported env)
idx=${1:-0}
hdr=$(mktemp 2>/dev/null) || hdr=/dev/null
code=$(curl -sS -o /dev/null -D "$hdr" -w '%{http_code}' --max-time 10 \
    -X POST "${EXCHANGE_URL%/}/api/orders" \
    -H 'Content-Type: application/json' \
    -H "X-API-Key: ${FLOOD_API_KEY}" \
    -H "Idempotency-Key: flood-${FLOOD_RUN_ID}-${idx}" \
    --data "${FLOOD_PAYLOAD}" 2>/dev/null) || code=000
retry=$(awk 'BEGIN { IGNORECASE = 1 } /^retry-after:/ { gsub("\r", "", $2); print $2; exit }' "$hdr")
[ "$hdr" = "/dev/null" ] || rm -f "$hdr"
printf '%s %s\n' "$code" "$retry"
exit 0
WORKER_EOF

export EXCHANGE_URL FLOOD_RUN_ID FLOOD_PAYLOAD
export FLOOD_API_KEY="$API_KEY"
XARGS_BASH=${BASH:-bash}

step "Flooding for ${FLOOD_SECONDS}s (~${RPS} rps)"
loop_start=$(date -u +%s)
deadline=$((SECONDS + FLOOD_SECONDS))
wave=0
while [ "$SECONDS" -lt "$deadline" ]; do
    wave=$((wave + 1))
    awk -v start=$((wave * WAVE_SIZE)) -v n="$WAVE_SIZE" \
        'BEGIN { for (i = 1; i <= n; i++) print start + i }' |
        xargs -P "$CONCURRENCY" -n 1 "$XARGS_BASH" "$WORKER" >> "$RESULTS"
    sleep "$WAVE_SLEEP"
done
loop_elapsed=$(( $(date -u +%s) - loop_start ))
if [ "$loop_elapsed" -lt 1 ]; then
    loop_elapsed=1
fi

sent=$(wc -l < "$RESULTS" | tr -d ' ')
achieved=$(awk -v n="$sent" -v s="$loop_elapsed" 'BEGIN { printf "%.1f", n / s }')
target_half=$(awk -v r="$RPS" 'BEGIN { printf "%d", r / 2 }')

step 'Flood summary'
log "requests=$sent elapsed=${loop_elapsed}s achieved_rps=${achieved} target_rps=$RPS waves=$wave"
awk '{ count[$1]++ } END { for (c in count) printf "  HTTP %s: %d\n", c, count[c] }' \
    "$RESULTS" | sort
if [ "$sent" -eq 0 ]; then
    die 'not a single request was sent: check EXCHANGE_URL and the worker output'
fi

total_2xx=$(awk '$1 ~ /^2[0-9][0-9]$/' "$RESULTS" | wc -l | tr -d ' ')
total_429=$(awk '$1 == 429' "$RESULTS" | wc -l | tr -d ' ')
total_5xx=$(awk '$1 ~ /^5[0-9][0-9]$/' "$RESULTS" | wc -l | tr -d ' ')
total_000=$(awk '$1 == "000"' "$RESULTS" | wc -l | tr -d ' ')
missing_retry=$(awk '$1 == 429 && (NF < 2 || $2 == "")' "$RESULTS" | wc -l | tr -d ' ')
log "2xx=$total_2xx 429=$total_429 5xx=$total_5xx connection_errors=$total_000 429_without_retry_after=$missing_retry"

expect_cmp "$total_429" '>' 0 'the flood is rate limited (429 responses)'
expect_eq "$missing_retry" 0 'every 429 carries a Retry-After header'
if [ "$total_5xx" -gt 0 ]; then
    warn "$total_5xx server error(s) under load - check exchange logs (429/RATE_LIMITED is the expected contract)"
fi
if [ "$total_000" -gt 0 ]; then
    warn "$total_000 request(s) failed at the transport level (connection reset/timeout under load)"
fi
if _num_ok "$achieved" '<' "$target_half"; then
    warn "achieved ${achieved} rps is far below the ${RPS} rps target (process spawn overhead on Windows/Git Bash?)"
fi

step 'Matching latency (Prometheus)'
if [ "$PROM_AVAILABLE" = "1" ]; then
    p50=$(prom_query "histogram_quantile(0.50, sum by (le) (rate(exchange_match_duration_seconds_bucket[${P99_WINDOW_SECONDS}s])))")
    p95=$(prom_query "histogram_quantile(0.95, sum by (le) (rate(exchange_match_duration_seconds_bucket[${P99_WINDOW_SECONDS}s])))")
    p99=$(prom_query "histogram_quantile(0.99, sum by (le) (rate(exchange_match_duration_seconds_bucket[${P99_WINDOW_SECONDS}s])))")
    if [ -n "$p99" ]; then
        log "match duration over the last ${P99_WINDOW_SECONDS}s: p50=${p50}s p95=${p95}s p99=${p99}s"
        expect_cmp "$p99" '<' "$P99_MAX_SECONDS" \
            "p99 match duration is below ${P99_MAX_SECONDS}s"
    else
        warn 'exchange_match_duration_seconds has no samples in the window - p99 assertion SKIPPED'
        warn 'this happens when every request was rejected by the limiter before matching; retry with a second key or higher limit'
    fi
else
    warn 'Prometheus is unavailable - p99 assertion SKIPPED'
fi

chaos_finish
