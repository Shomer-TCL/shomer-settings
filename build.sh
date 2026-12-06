#!/bin/sh
# Builds in one JVM (no forked daemon), sized for a small machine. Uses a local Gradle 8.14.
export JAVA_HOME="${JAVA_HOME:-$HOME/opt/jdk}"
export GRADLE_OPTS="-Xmx1536m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8"
GRADLE="${GRADLE:-$HOME/opt/gradle-8.14.5/bin/gradle}"
cd "$(dirname "$0")" && exec "$GRADLE" --no-daemon --max-workers=2 "$@"
