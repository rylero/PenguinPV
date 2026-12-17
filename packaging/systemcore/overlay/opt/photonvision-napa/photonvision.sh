#!/bin/sh
# Find a Java 25+ runtime on SystemCore, then start PhotonVision.
set -eu

DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
cd "$DIR"

find_java() {
    for candidate in \
        "${JAVA_HOME:-}/bin/java" \
        /usr/local/frc/JRE/bin/java \
        /usr/lib/jvm/java-25-openjdk/bin/java \
        /usr/lib/jvm/jdk-25*/bin/java \
        /usr/lib/jvm/temurin-25*/bin/java \
        /home/systemcore/wpilib/*/jdk/bin/java \
        /usr/bin/java \
        java
    do
        # shellcheck disable=SC2086
        for path in $candidate; do
            if [ -n "$path" ] && [ -x "$path" ]; then
                echo "$path"
                return 0
            fi
            if command -v "$path" >/dev/null 2>&1; then
                command -v "$path"
                return 0
            fi
        done
    done
    return 1
}

JAVA_BIN="$(find_java)" || {
    echo "photonvision-napa: no Java runtime found." >&2
    echo "Install a JDK 25 JRE (WPILib 2027) or set JAVA_HOME." >&2
    exit 1
}

echo "photonvision-napa: using $JAVA_BIN"
exec "$JAVA_BIN" -Xmx512m -XX:+UseG1GC -jar "$DIR/photonvision.jar"
