#!/usr/bin/env bash
# Runs ./gradlew with the given arguments. Tries again (3 times in all) only when a dependency or plugin could
# not be downloaded; a compile error or a failing test fails at once.
set -uo pipefail
log=$(mktemp)
for try in 1 2 3; do
  "${GRADLEW:-./gradlew}" "$@" 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  [[ $status == 0 ]] && exit 0
  if grep -Eq "Compilation error|There were failing tests|compiler for the error output" "$log" ||
     ! grep -Eq "could not resolve plugin artifact|Could not (resolve|download|GET|HEAD) |Downloading https://services.gradle.org.*failed|UnknownHostException" "$log"; then
    exit "$status"
  fi
  [[ $try == 3 ]] && exit "$status"
  echo "::warning::A download failed (try $try of 3); trying again in $((try * ${PAUSE:-30})) seconds."
  sleep $((try * ${PAUSE:-30}))
done
