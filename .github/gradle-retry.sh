#!/usr/bin/env bash
# Retry a Gradle invocation when Maven Central rate-limits the runner (HTTP 429).
#
# CI starts every Gradle job at the same time with an empty dependency cache, so
# a burst of parallel resolution can make Maven Central answer 429. Gradle treats
# that as a fatal error and aborts configuration before any test runs. This
# wrapper retries only that specific, transient failure; any other build or test
# failure is surfaced immediately without a retry.
#
# Usage: gradle-retry.sh ./gradlew <gradle arguments...>
# Env:   GRADLE_RETRY_ATTEMPTS (default 3), GRADLE_RETRY_BACKOFF (default 30s)

set -uo pipefail

max_attempts="${GRADLE_RETRY_ATTEMPTS:-3}"
backoff_seconds="${GRADLE_RETRY_BACKOFF:-30}"
attempt=1
log_file="$(mktemp)"
trap 'rm -f "$log_file"' EXIT

if [ "$#" -eq 0 ]; then
  echo "usage: $0 <gradle command> [args...]" >&2
  exit 2
fi

while true; do
  echo "::group::Gradle attempt ${attempt}/${max_attempts}"
  "$@" 2>&1 | tee "$log_file"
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

  echo "Maven Central returned HTTP 429. Retrying in ${backoff_seconds}s (attempt $((attempt + 1))/${max_attempts})..."
  sleep "$backoff_seconds"
  attempt=$((attempt + 1))
done
