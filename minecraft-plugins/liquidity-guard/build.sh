#!/usr/bin/env bash
# Builds LiquidityGuard.jar (Java 8 bytecode, for Paper 1.12.2) and runs the plain-JVM tests.
# Needs a JDK (11+ is fine) and Maven. Compile-time jars go in ./lib (not committed).
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p lib
get() {  # group:artifact:version from Maven Central
  local f="lib/$(echo "$1" | cut -d: -f2)-$(echo "$1" | cut -d: -f3).jar"
  [ -f "$f" ] && return 0
  mvn -q dependency:copy -Dartifact="$1" -DoutputDirectory=lib
}
[ -f lib/spigot-api-1.12.2.jar ] || curl -fsSL -o lib/spigot-api-1.12.2.jar \
  https://hub.spigotmc.org/nexus/content/repositories/snapshots/org/spigotmc/spigot-api/1.12.2-R0.1-SNAPSHOT/spigot-api-1.12.2-R0.1-20180712.012057-156.jar
[ -f lib/authme-5.6.0.jar ] || curl -fsSL -o lib/authme-5.6.0.jar \
  https://repo.codemc.io/repository/maven-public/fr/xephi/authme/5.6.0/authme-5.6.0.jar
get com.google.guava:guava:21.0
get commons-lang:commons-lang:2.6
get org.yaml:snakeyaml:1.19
CP=$(ls lib/*.jar | tr '\n' ':')
rm -rf out && mkdir -p out/main out/test
javac --release 8 -Xlint:-options -cp "$CP" -d out/main $(find src/main/java -name '*.java')
cp src/main/resources/* out/main/
(cd out/main && jar cf ../../LiquidityGuard.jar .)
javac --release 8 -Xlint:-options -cp "$CP:out/main" -d out/test $(find src/test/java -name '*.java')
java -cp "$CP:out/main:out/test" net.liquidity.guard.GuardTest
sha256sum LiquidityGuard.jar
