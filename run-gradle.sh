#!/usr/bin/env bash
# Run Gradle for the native app.
# On Frame's VM the Android toolchain (JDK, SDK, egress-proxy truststore)
# lives in ~/workspace/android-build-env — source it when present so the
# proxy token is taken from the runtime environment, never stored here.
# Anywhere else (CI, a developer machine) plain ./gradlew is used as-is.
# Usage: ./run-gradle.sh [gradle args...]
set -euo pipefail
cd "$(dirname "$0")"
if [ -f "$HOME/workspace/android-build-env/env.sh" ]; then
  # shellcheck disable=SC1091
  source "$HOME/workspace/android-build-env/env.sh"
fi
exec ./gradlew "$@"
