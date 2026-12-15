#!/usr/bin/env bash
# Chaos 4.2 - restart the exchange in the middle of trading.
#
# Scenario:
#   1. Place a resting BUY, try to execute a trade, drive a little order churn.
#   2. Snapshot the buyer portfolio, the resting order and the order book.
#   3. `docker restart <exchange container>` and wait for /actuator/health.
#   4. Compare the portfolio, the resting order and the book with the snapshot,
#      then execute one more trade to prove matching still works.
#   5. Fetch /internal/reconcile/portfolios before and after the restart and
#      fail when the diff between the two snapshots is not 0.
#
# The reconcile diff is the number of portfolio rows that changed across the
# restart (balanceMinor / reservedMinor / kind / displayName). Expected: 0.
# A restart must not move money; it only re-reads PostgreSQL.
#
# Environment (all optional unless noted):
#   EXCHANGE_URL                default http://localhost:8081
#   PROM_URL                    default http://localhost:9090
#   BUYER_API_KEY               default $API_KEY - player with funds
#   SELLER_API_KEY              default $MM_API_KEY - player that owns shares
#                               (the bootstrap market maker). A created player has
#                               no shares, so a real trade needs the MM key.
#   MM_API_KEY                  default change-me-bootstrap-mm-key (BOOTSTRAP_MM_API_KEY)
#   ADMIN_TOKEN                 optional - used only to report diagnostics
#   INTERNAL_TOKEN              default change-me-internal-token (X-Internal-Token)
#   TICKER                      default: first TRADING instrument
#   SEED_PRICE_MINOR            default 1    (resting BUY price, below the book)
#   SEED_QTY                    default 10
#   TRADING_SECONDS             default 10   (order churn before the restart)
#   RESTART_TIMEOUT_SECONDS     default 180  (wait for health after restart)
#   SETTLE_SECONDS              default 3    (let async writes settle)
#   RECONCILE_MAX_DIFF          default 0
#   CONTAINER_EXCHANGE
#
# Requires: curl, docker, jq (jq is required for the reconcile comparison;
# without it the reconcile diff is printed but skipped).
#
# Exit code: 0 - every check passed, 1 - at least one check failed.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

BUYER_API_KEY=${BUYER_API_KEY:-${API_KEY:-}}
MM_API_KEY=${MM_API_KEY:-change-me-bootstrap-mm-key}
SELLER_API_KEY=${SELLER_API_KEY:-$MM_API_KEY}
TICKER=${TICKER:-}
SEED_PRICE_MINOR=${SEED_PRICE_MINOR:-1}
SEED_QTY=${SEED_QTY:-10}
TRADING_SECONDS=${TRADING_SECONDS:-10}
RESTART_TIMEOUT_SECONDS=${RESTART_TIMEOUT_SECONDS:-180}
SETTLE_SECONDS=${SETTLE_SECONDS:-3}
RECONCILE_MAX_DIFF=${RECONCILE_MAX_DIFF:-0}

WORK_DIR=$(mktemp -d)
cleanup() { rm -rf "$WORK_DIR"; }
trap cleanup EXIT

# --- helpers local to this scenario --------------------------------------
portfolio_signature() {
    # portfolio_signature API_KEY -> normalized balance/reserved/positions.
    api_get /api/portfolio "$1"
    [ "$HTTP_CODE" = "200" ] || return 1
    if has_jq; then
        printf '%s' "$HTTP_BODY" |
            jq -Sc '[.balanceMinor, .reservedMinor, (.positions | sort_by(.ticker))]'
    else
        printf '%s' "$HTTP_BODY" | tr -d '[:space:]'
    fi
}

order_state() {
    # order_state API_KEY ORDER_ID -> "STATUS:filledQuantity"
    api_get "/api/orders/$2" "$1"
    [ "$HTTP_CODE" = "200" ] || return 1
    printf '%s:%s' "$(json_field status)" "$(json_field filledQuantity)"
}

orderbook_signature() {
    # orderbook_signature -> "ticker bids=N asks=N bestBid=.. bestAsk=.. last=.."
    http_call GET "/api/orderbook/${TICKER}?depth=20" -H "X-API-Key: $BUYER_API_KEY"
    [ "$HTTP_CODE" = "200" ] || return 1
    local bids asks best_bid best_ask last
    if has_jq; then
        bids=$(printf '%s' "$HTTP_BODY" | jq -r '.bids | length')
        asks=$(printf '%s' "$HTTP_BODY" | jq -r '.asks | length')
        best_bid=$(printf '%s' "$HTTP_BODY" | jq -r '.bids[0].priceMinor // "-"')
        best_ask=$(printf '%s' "$HTTP_BODY" | jq -r '.asks[0].priceMinor // "-"')
        last=$(printf '%s' "$HTTP_BODY" | jq -r '.lastPriceMinor // "-"')
    else
        bids=$(printf '%s' "$HTTP_BODY" | grep -o '"priceMinor"' | wc -l | tr -d ' ')
        asks='?'
        best_bid='?'
        best_ask='?'
        last=$(json_field lastPriceMinor)
    fi
    printf 'bids=%s asks=%s bestBid=%s bestAsk=%s last=%s' \
        "$bids" "$asks" "$best_bid" "$best_ask" "$last"
}

trades_count() {
    # trades_count API_KEY TICKER -> number of the player's trades on the ticker.
    api_get "/api/trades?mine=true&ticker=${TICKER}" "$1"
    [ "$HTTP_CODE" = "200" ] || { printf '0'; return 0; }
    if has_jq; then
        printf '%s' "$HTTP_BODY" | jq -r 'length'
    else
        printf '%s' "$HTTP_BODY" | grep -o '"tradeId"' | wc -l | tr -d ' '
    fi
}

fetch_reconcile() {
    # fetch_reconcile OUTPUT_JSON
    http_call GET /internal/reconcile/portfolios -H "X-Internal-Token: $INTERNAL_TOKEN"
    [ "$HTTP_CODE" = "200" ] || return 1
    printf '%s' "$HTTP_BODY" > "$1"
}

print_reconcile() {
    if ! has_jq; then
        printf '%s\n' "$(printf '%s' "$1" | cut -c1-2000)"
        return 0
    fi
    jq -r '
        ["playerId","displayName","kind","balanceMinor","reservedMinor"],
        (.[] | [(.playerId | .[0:8]), .displayName, .kind,
                (.balanceMinor | tostring), (.reservedMinor | tostring)])
        | @tsv' "$1" | head -n 31 | column -t -s $'\t' 2>/dev/null ||
        jq -r '.[] | [.playerId, .displayName, .kind, .balanceMinor, .reservedMinor] | @tsv' "$1"
}

# --- preflight ------------------------------------------------------------
step 'Preflight'
need_cmd curl
need_cmd docker
need_cmd awk
need_cmd diff
[ -n "$BUYER_API_KEY" ] || die 'set API_KEY (or BUYER_API_KEY): buyer that places orders'
[ -n "$SELLER_API_KEY" ] || die 'set SELLER_API_KEY (or MM_API_KEY): seller that owns shares'
log "exchange=$EXCHANGE_URL container=$CONTAINER_EXCHANGE project=$(compose_project)"
if has_jq; then
    log 'jq found: reconcile diff will be computed'
else
    warn 'jq not found: reconcile diff cannot be computed, only the raw response is printed'
fi
wait_for_health 60

TICKER=$(resolve_ticker "$BUYER_API_KEY")
log "ticker=$TICKER buyer=${BUYER_API_KEY:0:6}... seller=${SELLER_API_KEY:0:6}..."

step 'Seeding a resting order'
place_order "$BUYER_API_KEY" BUY LIMIT "$SEED_QTY" "$SEED_PRICE_MINOR" "$TICKER" "$(gen_id)"
case "$HTTP_CODE" in
    200|201) ;;
    *) die "seed BUY was rejected: HTTP $HTTP_CODE $(json_error_code) $(json_field detail)" ;;
esac
SEED_ORDER_ID=$(json_field orderId)
[ -n "$SEED_ORDER_ID" ] || die 'seed BUY returned no orderId'
log "resting BUY orderId=$SEED_ORDER_ID status=$(json_field status) price=$SEED_PRICE_MINOR qty=$SEED_QTY"

step 'Pre-restart trade attempt'
trade_available=1
place_order "$SELLER_API_KEY" SELL LIMIT 1 "$SEED_PRICE_MINOR" "$TICKER" "$(gen_id)"
case "$HTTP_CODE" in
    200|201)
        log "SELL orderId=$(json_field orderId) status=$(json_field status) filledQuantity=$(json_field filledQuantity)"
        if [ "$(json_field filledQuantity)" = "0" ]; then
            warn 'the SELL did not fill (no crossable liquidity) - post-restart matching check will still run'
        fi
        ;;
    422|409)
        warn "the SELL was rejected (HTTP $HTTP_CODE $(json_error_code)): seller has no shares on $TICKER."
        warn 'this is expected for a plain player; set SELLER_API_KEY to the bootstrap market-maker key (BOOTSTRAP_MM_API_KEY)'
        trade_available=0
        ;;
    *)
        die "SELL failed: HTTP $HTTP_CODE $(json_error_code)"
        ;;
esac

step "Order churn for ${TRADING_SECONDS}s (mid-trading state)"
deadline=$((SECONDS + TRADING_SECONDS))
placed=0
while [ "$SECONDS" -lt "$deadline" ]; do
    place_order "$BUYER_API_KEY" BUY LIMIT 1 1 "$TICKER" "$(gen_id)"
    if [ "$HTTP_CODE" = "201" ] || [ "$HTTP_CODE" = "200" ]; then
        churn_id=$(json_field orderId)
        placed=$((placed + 1))
        if [ -n "$churn_id" ]; then
            cancel_order "$BUYER_API_KEY" "$churn_id"
            [ "$HTTP_CODE" = "200" ] || warn "cancel $churn_id returned HTTP $HTTP_CODE"
        fi
    else
        warn "churn order rejected: HTTP $HTTP_CODE $(json_error_code)"
    fi
    sleep 0.1
done
log "orders placed and cancelled: $placed"

sleep "$SETTLE_SECONDS"

step 'Snapshot before restart'
BUYER_PORTFOLIO_BEFORE=$(portfolio_signature "$BUYER_API_KEY") ||
    die 'cannot read /api/portfolio before the restart'
SEED_STATE_BEFORE=$(order_state "$BUYER_API_KEY" "$SEED_ORDER_ID") ||
    die 'cannot read the resting order before the restart'
BOOK_BEFORE=$(orderbook_signature) || die 'cannot read the order book before the restart'
TRADES_BEFORE=$(trades_count "$BUYER_API_KEY")
log "portfolio: $BUYER_PORTFOLIO_BEFORE"
log "resting order: $SEED_STATE_BEFORE"
log "order book: $BOOK_BEFORE"
log "buyer trades on $TICKER: $TRADES_BEFORE"

reconcile_before=0
RECONCILE_BEFORE="$WORK_DIR/reconcile-before.json"
RECONCILE_BEFORE_TSV="$WORK_DIR/reconcile-before.tsv"
if has_jq && fetch_reconcile "$RECONCILE_BEFORE"; then
    reconcile_before=1
    jq -r 'sort_by(.playerId)[]
        | [.playerId, .displayName, .kind,
           (.balanceMinor | tostring), (.reservedMinor | tostring)] | @tsv' \
        "$RECONCILE_BEFORE" > "$RECONCILE_BEFORE_TSV"
    log "reconcile before restart: $(jq -r 'length' "$RECONCILE_BEFORE") portfolio row(s)"
    print_reconcile "$RECONCILE_BEFORE"
else
    warn "GET /internal/reconcile/portfolios failed (HTTP $HTTP_CODE); set INTERNAL_TOKEN and install jq to enable the diff check"
fi

step "Restarting container $CONTAINER_EXCHANGE"
restart_started=$(date -u +%s)
docker restart "$CONTAINER_EXCHANGE" >/dev/null
wait_for_health "$RESTART_TIMEOUT_SECONDS"
sleep "$SETTLE_SECONDS"
log "restart completed in $(( $(date -u +%s) - restart_started ))s"

step 'Snapshot after restart'
BUYER_PORTFOLIO_AFTER=$(portfolio_signature "$BUYER_API_KEY") ||
    die 'cannot read /api/portfolio after the restart'
SEED_STATE_AFTER=$(order_state "$BUYER_API_KEY" "$SEED_ORDER_ID") ||
    die 'cannot read the resting order after the restart'
BOOK_AFTER=$(orderbook_signature) || die 'cannot read the order book after the restart'
log "portfolio: $BUYER_PORTFOLIO_AFTER"
log "resting order: $SEED_STATE_AFTER"
log "order book: $BOOK_AFTER"

expect_eq "$BUYER_PORTFOLIO_AFTER" "$BUYER_PORTFOLIO_BEFORE" \
    'buyer balance/reserved/positions are identical after the restart'
expect_eq "$SEED_STATE_AFTER" "$SEED_STATE_BEFORE" \
    'the resting order survived the restart (status and filledQuantity unchanged)'
case "$SEED_STATE_AFTER" in
    OPEN:*|PARTIALLY_FILLED:*) pass "the resting order is still open after the restart ($SEED_STATE_AFTER)" ;;
    *) fail "the resting order is not open after the restart ($SEED_STATE_AFTER)" ;;
esac
log "order book after restart: $BOOK_AFTER (depth comparison is informational)"

step 'Trading after restart'
if [ "$trade_available" = "1" ]; then
    place_order "$SELLER_API_KEY" SELL LIMIT 1 "$SEED_PRICE_MINOR" "$TICKER" "$(gen_id)"
    case "$HTTP_CODE" in
        200|201)
            filled=$(json_field filledQuantity)
            log "SELL after restart orderId=$(json_field orderId) status=$(json_field status) filledQuantity=$filled"
            expect_cmp "$filled" '>' 0 'a new order still matches after the restart (filledQuantity > 0)'
            ;;
        *)
            fail "order after restart was rejected: HTTP $HTTP_CODE $(json_error_code)"
            ;;
    esac
    sleep "$SETTLE_SECONDS"
    TRADES_AFTER=$(trades_count "$BUYER_API_KEY")
    log "buyer trades on $TICKER after restart: $TRADES_AFTER (before: $TRADES_BEFORE)"
else
    warn 'seller has no shares: post-restart match check SKIPPED (orders are still verified above)'
    place_order "$BUYER_API_KEY" BUY LIMIT 1 1 "$TICKER" "$(gen_id)"
    case "$HTTP_CODE" in
        200|201) pass 'new order is accepted after the restart' ;;
        *) fail "new order after restart was rejected: HTTP $HTTP_CODE $(json_error_code)" ;;
    esac
fi

step 'Portfolio reconcile'
reconcile_check_ran=0
reconcile_failures_before=$CHAOS_FAILURES
if [ "$reconcile_before" = "1" ] && fetch_reconcile "$WORK_DIR/reconcile-after.json"; then
    reconcile_check_ran=1
    RECONCILE_AFTER="$WORK_DIR/reconcile-after.json"
    RECONCILE_AFTER_TSV="$WORK_DIR/reconcile-after.tsv"
    jq -r 'sort_by(.playerId)[]
        | [.playerId, .displayName, .kind,
           (.balanceMinor | tostring), (.reservedMinor | tostring)] | @tsv' \
        "$RECONCILE_AFTER" > "$RECONCILE_AFTER_TSV"

    rows_before=$(wc -l < "$RECONCILE_BEFORE_TSV" | tr -d ' ')
    rows_after=$(wc -l < "$RECONCILE_AFTER_TSV" | tr -d ' ')
    diff_lines=$(diff "$RECONCILE_BEFORE_TSV" "$RECONCILE_AFTER_TSV" | grep -c '^[<>]' || true)
    violations=$(jq '[.[] | select((.reservedMinor < 0) or (.reservedMinor > .balanceMinor))] | length' \
        "$RECONCILE_AFTER")

    log "reconcile rows before=$rows_before after=$rows_after diff=$diff_lines invariant_violations=$violations"
    if [ "$diff_lines" != "0" ]; then
        printf '%s\n' '--- changed reconcile rows (before/after) ---'
        diff "$RECONCILE_BEFORE_TSV" "$RECONCILE_AFTER_TSV" || true
    fi

    expect_eq "$rows_before" "$rows_after" 'reconcile returns the same number of portfolios'
    expect_cmp "$diff_lines" '<=' "$RECONCILE_MAX_DIFF" \
        'reconcile diff across the restart is 0 (no money moved)'
    expect_eq "$violations" 0 'reservedMinor <= balanceMinor for every portfolio'
else
    warn "no post-restart reconcile snapshot (HTTP $HTTP_CODE): diff check SKIPPED"
fi

if [ "$reconcile_check_ran" = "1" ] && [ "$CHAOS_FAILURES" -eq "$reconcile_failures_before" ]; then
    pass 'reconcile diff = 0: restart did not change any portfolio'
fi

chaos_finish
