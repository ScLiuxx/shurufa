#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ ! -f "${JAVA_HOME:-}/include/jni.h" ]]; then
    echo "Set JAVA_HOME to a JDK with JNI headers." >&2
    exit 1
fi
binary=$(mktemp /tmp/shurufa-jni.XXXXXX)
trap 'rm -f -- "$binary"' EXIT
"${CXX:-c++}" -std=c++17 -Wall -Wextra -Werror -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    scripts/jni-smoke.cpp -o "$binary"
"$binary"
