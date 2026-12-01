#!/usr/bin/env bash
#
# Mutation testing (PIT): changes to the code that the tests would not notice. This module's tests cover the framework
# and the Store's modules, beside each module's own tests, so every one of them is mutated — through PIT's command
# line, on the classes each module compiled for the JVM. It is not part of the build.
#
# Usage (from anywhere):
#   ./mutation.sh                                  # every framework and Store class
#   ./mutation.sh 'br.com.wdc.framework.jooq.*'    # the classes matching the globs (comma separated)
#
# Report: build/pit-reports/index.html (and mutations.csv). The generated properties (*Properties) stay out: their
# random samples would kill a mutant one run and not the next. The test that starts a PostgreSQL server stays out too:
# PIT kills a test process that takes too long, and the server it started would stay. PIT_THREADS sets the threads
# (default 6);
# PIT_TESTS narrows the tests that run (default br.com.wdc.*); PIT_SKIP_BUILD=1 skips the compilation.
#
# Kotlin compiles to more bytecode than its source shows (null checks, the state machine of a suspend function, default
# arguments), and PIT mutates bytecode: a mutant that survives in a line with none of the logic it names is one of
# those, not a missing test.
set -euo pipefail

TESTS_DIR="$(cd "$(dirname "$0")" && pwd)"
FONTES_DIR="$(cd "$TESTS_DIR/../.." && pwd)"
TARGETS="${1:-br.com.wdc.*}"

cd "$FONTES_DIR"
# the classes of every module for the JVM, their tests', and the two classpaths written down (PIT_SKIP_BUILD=1 runs
# on what is already compiled)
[ -n "${PIT_SKIP_BUILD:-}" ] || ./gradlew -q :store-tests:mutationClasspath testClasses jvmTestClasses

CLASSPATH=""
MUTABLE=()
SOURCES=()
add() { CLASSPATH="${CLASSPATH:+$CLASSPATH:}$1"; }
while IFS= read -r entry; do
  case "$entry" in
    "$FONTES_DIR"/*/build/libs/*.jar)
      # a module of this project: its jar is swapped for the classes it compiled — those are what PIT mutates, with
      # the sources beside them for the report — and the module's own tests count too
      module="${entry%/build/libs/*}"
      for classes in build/classes/kotlin/jvm/main build/classes/kotlin/main build/classes/java/main; do
        [ -d "$module/$classes" ] && { add "$module/$classes"; MUTABLE+=("$module/$classes"); }
      done
      for extra in build/processedResources/jvm/main build/resources/main \
        build/classes/kotlin/jvm/test build/classes/kotlin/test build/classes/java/test \
        build/processedResources/jvm/test build/resources/test; do
        [ -d "$module/$extra" ] && add "$module/$extra"
      done
      for sources in src/commonMain/kotlin src/jvmCommonMain/kotlin src/jvmMain/kotlin src/main/kotlin src/main/java; do
        [ -d "$module/$sources" ] && SOURCES+=("$module/$sources")
      done
      ;;
    *) add "$entry" ;;
  esac
done < <(cat "$TESTS_DIR/build/mutation/test-classpath.txt"; echo)
while IFS= read -r entry; do
  [ -n "$entry" ] && add "$entry"
done < <(cat "$TESTS_DIR/build/mutation/pit-classpath.txt"; echo)

join() { local IFS=,; echo "$*"; }

# Generated code (the jOOQ schema, the UI text catalog, the design tokens) is not mutated: its generators are tested
GENERATED='br.com.wdc.store.persistence.scheme.*,br.com.wdc.store.i18n.*,br.com.wdc.store.design.*'

# the fixtures the remote host's conformance test reads
CONFORMANCE="$FONTES_DIR/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/conformance"

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
cd "$TESTS_DIR"
"$JAVA" -cp "$CLASSPATH" org.pitest.mutationtest.commandline.MutationCoverageReport \
  --classPath "$CLASSPATH" \
  --mutableCodePaths "$(join "${MUTABLE[@]}")" \
  --sourceDirs "$(join "${SOURCES[@]}")" \
  --targetClasses "$TARGETS" \
  --targetTests "${PIT_TESTS:-br.com.wdc.*}" \
  --excludedTestClasses '*Properties,*PostgresJsonQueryTest' \
  --excludedClasses "$GENERATED" \
  --threads "${PIT_THREADS:-6}" \
  --outputFormats HTML,CSV \
  --reportDir "$TESTS_DIR/build/pit-reports" \
  --timestampedReports=false \
  --jvmArgs "-ea,-Djava.awt.headless=true,-Dconformance.dir=$CONFORMANCE" \
  --failWhenNoMutations=false
