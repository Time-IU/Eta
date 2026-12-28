#!/bin/sh
# Test the production Release Kotlin classes without resolving JUnit/Robolectric online.
set -eu
: "${GRADLE_HOME:?path to cached Gradle distribution}"
: "${GRADLE_USER_HOME:?path to the cache used by assembleRelease}"
cd "$(CDPATH='' cd -- "$(dirname -- "$0")/../.." && pwd)"
classes="$PWD/app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes"
test -d "$classes" || { echo 'Run :app:assembleRelease first' >&2; exit 1; }
lib=$GRADLE_HOME/lib
jars=$GRADLE_USER_HOME/caches/modules-2/files-2.1
transforms=$GRADLE_USER_HOME/caches/$(basename "$GRADLE_HOME" | sed 's/^gradle-//')/transforms
# Only cache jars; exclude AGP's compile-only API stubs and instrumented plugin jars.
cp="$classes:$(find "$lib" -name 'kotlin-stdlib-[0-9]*.jar' | head -1)"
cp="$cp:$(find "$jars" -name 'markdown-jvm-*.jar' -o -name 'fastutil-core-*.jar' | sort | paste -sd ':')"
serialization_version=$(sed -n 's/^kotlinx-serialization = "\([^"]*\)"$/\1/p' gradle/libs.versions.toml)
test -n "$serialization_version" || { echo 'Missing kotlinx.serialization version in catalog' >&2; exit 1; }
for module in core json; do
    artifact="kotlinx-serialization-$module-jvm"
    jar=$(find "$jars/org.jetbrains.kotlinx/$artifact/$serialization_version" -name "$artifact-$serialization_version.jar" -print -quit 2>/dev/null || true)
    test -r "$jar" || { echo "Missing cached dependency: $artifact:$serialization_version" >&2; exit 1; }
    cp="$cp:$jar"
done
cp="$cp:$(find "$transforms" -path '*/transformed/*' \( -name '*-runtime.jar' -o -name 'runtime-android.jar' -o -name '*ratex*.jar' \) | sort | paste -sd ':')"
json_version=$(sed -n 's/^json = "\([^"]*\)"$/\1/p' gradle/libs.versions.toml)
json_jar=${ORG_JSON_JAR:-$(find "$jars/org.json/json/$json_version" -name "json-$json_version.jar" -print -quit 2>/dev/null || true)}
if [ ! -r "$json_jar" ]; then
    echo "FAIL [Protocol/JVM] Missing org.json:$json_version; set ORG_JSON_JAR or restore cached dependency. Nothing passed." >&2
    exit 1
fi
cp="$cp:$json_jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT HUP INT TERM
nice -n 15 "${JAVA:-java}" -Xmx512m -XX:ActiveProcessorCount=1 -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -classpath "$cp" -Xfriend-paths="$classes" -d "$out" scripts/custom/RichReplyOfflineCheck.kt
nice -n 15 "${JAVA:-java}" -Xmx256m -XX:ActiveProcessorCount=1 -cp "$out:$cp" io.github.mangi.eta.ui.markdown.RichReplyOfflineCheckKt "$@"
