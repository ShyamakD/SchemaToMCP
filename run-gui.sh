#!/bin/sh
# Launches the SchemaToMCP GUI on JDK 21 (JavaFX 21 does not start on newer JDKs
# such as 27, which no longer ship the jdk.jsobject module).
# Usage: ./run-gui.sh
set -e
cd "$(dirname "$0")"

if [ -z "$JAVA_HOME" ] || ! "$JAVA_HOME/bin/java" -version 2>&1 | grep -q '"21'; then
  for candidate in \
    /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
    /usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home; do
    if [ -x "$candidate/bin/java" ]; then
      JAVA_HOME="$candidate"
      break
    fi
  done
fi

if [ -z "$JAVA_HOME" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
  echo "JDK 21 not found. Install it (brew install openjdk@21) or set JAVA_HOME to a JDK 21." >&2
  exit 1
fi

export JAVA_HOME
exec mvn -q javafx:run
