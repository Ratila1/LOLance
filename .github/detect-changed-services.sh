#!/usr/bin/env bash
# Report which CI service jobs need to run for the current change set.
#
# CI always starts this job, even when a PR only touches docs. Jobs for services
# with no relevant changes are then skipped instead of rebuilding everything.
# Shared inputs fan out to every job they can affect.
#
# Inputs (environment):
#   GITHUB_EVENT_NAME, GITHUB_SHA
#   PR_BASE_SHA, PR_HEAD_SHA       for pull_request events
#   MERGE_GROUP_BASE_SHA, MERGE_GROUP_HEAD_SHA for merge_group events
#   PUSH_BEFORE_SHA                for push events
#
# Outputs: "<service>=true|false" lines, both on stdout and in $GITHUB_OUTPUT.
# If Git cannot resolve the comparison range, every service is enabled: a
# broken diff must never turn into a false green check.

set -euo pipefail

ALL_SERVICES=(
  exchange_service market_maker web_ui contracts security_starter
  graphql_bff hype_news notification_service memeservice meme_source
  meme_starter market_data_service crowd_simulator
)

# These projects are subprojects of the root Gradle build, so its build scripts
# and wrapper affect all of them.
ROOT_GRADLE_SERVICES=(
  contracts security_starter graphql_bff hype_news notification_service
  memeservice market_data_service crowd_simulator
)

# The root retry helper is called by every Gradle job in every workflow.
RETRY_SCRIPT_SERVICES=(
  exchange_service market_maker contracts security_starter graphql_bff
  hype_news notification_service memeservice market_data_service crowd_simulator
)

# Services whose job lives in .github/workflows/ci.yml. A change to that
# workflow must re-verify all of them, but not the standalone workflows.
CI_WORKFLOW_SERVICES=(
  exchange_service market_maker web_ui contracts security_starter
  graphql_bff hype_news notification_service memeservice meme_source
  meme_starter
)

declare -A affected=()
mark() { affected["$1"]=1; }
mark_all() {
  local service
  for service in "${ALL_SERVICES[@]}"; do
    mark "$service"
  done
}
mark_group() {
  local service
  for service in "$@"; do
    mark "$service"
  done
}

event="${GITHUB_EVENT_NAME:-}"
head_sha="${PR_HEAD_SHA:-${MERGE_GROUP_HEAD_SHA:-${GITHUB_SHA:-}}}"
base_sha=""
range_kind="two-dot"
run_all=false

case "$event" in
  pull_request|pull_request_target)
    base_sha="${PR_BASE_SHA:-}"
    range_kind="three-dot"
    ;;
  merge_group)
    base_sha="${MERGE_GROUP_BASE_SHA:-}"
    range_kind="three-dot"
    ;;
  push)
    base_sha="${PUSH_BEFORE_SHA:-}"
    ;;
  workflow_dispatch)
    run_all=true
    ;;
  *)
    run_all=true
    ;;
esac

if [[ -z "$base_sha" || -z "$head_sha" || "$base_sha" =~ ^0+$ ]]; then
  run_all=true
fi

tmp_file=""
cleanup() { if [[ -n "$tmp_file" ]]; then rm -f "$tmp_file"; fi; }
trap cleanup EXIT

if [[ "$run_all" == false ]]; then
  if ! git cat-file -e "${base_sha}^{commit}" 2>/dev/null ||
     ! git cat-file -e "${head_sha}^{commit}" 2>/dev/null; then
    echo "Change detection: cannot resolve ${base_sha} or ${head_sha}; running all services." >&2
    run_all=true
  fi
fi

if [[ "$run_all" == true ]]; then
  echo "Change detection: running all services (event=${event:-unknown})."
  mark_all
else
  if [[ "$range_kind" == "three-dot" ]]; then
    diff_range="${base_sha}...${head_sha}"
  else
    diff_range="${base_sha}..${head_sha}"
  fi

  tmp_file="$(mktemp)"
  if git diff --name-only --no-renames "$diff_range" > "$tmp_file"; then
    changed_count="$(wc -l < "$tmp_file" | tr -d '[:space:]')"
    echo "Change detection: ${changed_count} changed path(s) in ${diff_range}."
    while IFS= read -r path; do
      [[ -z "$path" ]] && continue
      case "$path" in
        services/exchange-service/*)
          mark exchange_service
          ;;
        services/market-maker/*)
          mark market_maker
          ;;
        services/web-ui/*)
          mark web_ui
          ;;
        contracts/*)
          mark contracts
          # Every producer/consumer of Kafka events depends on the contracts
          # project directly (notification, memeservice, market-data,
          # crowd-simulator and exchange via the composite build).
          mark notification_service
          mark memeservice
          mark market_data_service
          mark crowd_simulator
          mark exchange_service
          ;;
        libs/security-starter/*)
          mark security_starter
          # notification-service depends on the security starter directly.
          mark notification_service
          ;;
        services/graphql-bff/*)
          mark graphql_bff
          ;;
        services/hype-news/*)
          mark hype_news
          ;;
        services/notification-service/*)
          mark notification_service
          ;;
        services/memeservice/*)
          mark memeservice
          ;;
        services/meme-source/*)
          mark meme_source
          ;;
        services/meme-starter/*)
          mark meme_starter
          ;;
        services/market-data-service/*)
          mark market_data_service
          ;;
        services/crowd-simulator/*)
          mark crowd_simulator
          ;;
        build.gradle.kts|settings.gradle.kts|gradle.properties|gradlew|gradlew.bat|gradle/*)
          mark_group "${ROOT_GRADLE_SERVICES[@]}"
          ;;
        .dockerignore)
          # The standalone service workflows build their images with the
          # repository root as the Docker build context.
          mark market_data_service
          mark crowd_simulator
          ;;
        .github/gradle-retry.sh)
          mark_group "${RETRY_SCRIPT_SERVICES[@]}"
          ;;
        .github/detect-changed-services.sh)
          mark_all
          ;;
        .github/workflows/ci.yml)
          mark_group "${CI_WORKFLOW_SERVICES[@]}"
          ;;
        .github/workflows/market-data-service.yml)
          mark market_data_service
          ;;
        .github/workflows/crowd-simulator.yml)
          mark crowd_simulator
          ;;
      esac
    done < "$tmp_file"
  else
    echo "Change detection: git diff failed for ${diff_range}; running all services." >&2
    mark_all
  fi
fi

for service in "${ALL_SERVICES[@]}"; do
  value=false
  if [[ -n "${affected[$service]:-}" ]]; then
    value=true
  fi
  printf '%s=%s\n' "$service" "$value"
  if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
    printf '%s=%s\n' "$service" "$value" >> "$GITHUB_OUTPUT"
  fi
done
