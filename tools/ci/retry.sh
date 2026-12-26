#!/usr/bin/env bash
# Retries a command once to survive transient network failures on cold-cache CI runners,
# such as Maven Central 429 responses or a Gradle Plugin Portal timeout.
set -u

status=0
for attempt in 1 2; do
    if "$@"; then
        exit 0
    else
        status=$?
    fi
    if [ "$attempt" -eq 1 ]; then
        echo "Attempt 1 failed with exit code ${status}; retrying in 15s..." >&2
        sleep 15
    fi
done
exit "${status}"
