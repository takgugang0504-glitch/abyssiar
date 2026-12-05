#!/usr/bin/env sh
set -eu
if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle was not found. Open this folder in IntelliJ IDEA or install Gradle 8+ and try again." >&2
  exit 1
fi
gradle build
printf '\nBuild finished. Look in build/libs/ for the mod JAR.\n'
