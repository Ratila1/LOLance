#!/usr/bin/env bash
# Retry a Gradle invocation when Maven Central rate-limits the runner (HTTP 429).
#
# CI starts many Gradle jobs at once with empty dependency caches, so Maven
# Central can keep answering 429 for several minutes. Retry only that specific,
# transient failure; any other build or test failure is surfaced immediately
# without a retry. Exponential backoff outlasts the throttle, and jitter keeps
# jobs from retrying in lockstep and recreating the burst.
#
# Usage: gradle-retry.sh ./gradlew <gradle arguments...>
# Env:   GRADLE_RETRY_ATTEMPTS (default 5)
#        GRADLE_RETRY_BACKOFF (initial delay in seconds, default 30)
#        GRADLE_RETRY_MAX_BACKOFF (delay cap in seconds, default 300)
#        GRADLE_RETRY_JITTER (maximum random extra seconds, default 15)

set -uo pipefail

max_attempts="${GRADLE_RETRY_ATTEMPTS:-5}"
backoff_seconds="${GRADLE_RETRY_BACKOFF:-30}"
max_backoff_seconds="${GRADLE_RETRY_MAX_BACKOFF:-300}"
jitter_seconds="${GRADLE_RETRY_JITTER:-15}"
attempt=1
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mirror_init="${script_dir}/maven-central-mirror.init.gradle"
gradle_args=()
if [ -f "$mirror_init" ]; then
  gradle_args+=(--init-script "$mirror_init")
fi
log_file="$(mktemp)"
trap 'rm -f "$log_file"' EXIT

if [ "$#" -eq 0 ]; then
  echo "usage: $0 <gradle command> [args...]" >&2
  exit 2
fi

while true; do
  echo "::group::Gradle attempt ${attempt}/${max_attempts}"
  "$@" "${gradle_args[@]}" 2>&1 | tee "$log_file"
  status=${PIPESTATUS[0]}
  echo "::endgroup::"

  if [ "$status" -eq 0 ]; then
    exit 0
  fi

  if ! grep -Eq '(HTTP 429|429 Too Many Requests|Status code 429|Too Many Requests)' "$log_file"; then
    echo "Gradle failed with exit code ${status}; the failure was not an HTTP 429 rate limit, so it will not be retried."
    exit "$status"
  fi

  if [ "$attempt" -ge "$max_attempts" ]; then
    echo "Gradle is still being rate-limited after ${attempt} attempts; failing the job."
    exit "$status"
  fi

  exponent=$((attempt - 1))
  if [ "$exponent" -gt 8 ]; then
    exponent=8
  fi
  delay_seconds=$((backoff_seconds * (1 << exponent)))
  if [ "$delay_seconds" -gt "$max_backoff_seconds" ]; then
    delay_seconds="$max_backoff_seconds"
  fi
  delay_seconds=$((delay_seconds + RANDOM % (jitter_seconds + 1)))
  if [ "$delay_seconds" -gt "$max_backoff_seconds" ]; then
    delay_seconds="$max_backoff_seconds"
  fi

  echo "Maven Central returned HTTP 429. Retrying in ${delay_seconds}s (attempt $((attempt + 1))/${max_attempts})..."
  sleep "$delay_seconds"
  attempt=$((attempt + 1))
done
