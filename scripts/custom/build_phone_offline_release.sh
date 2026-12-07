#!/bin/sh
set -eu
cd "$(CDPATH='' cd -- "$(dirname -- "$0")/../.." && pwd)"
: "${GRADLE_HOME:?}" "${GRADLE_USER_HOME:?}" "${ANDROID_HOME:?}" "${ETA_AAPT2:?}" "${ETA_GRADLE_INIT:?}"
profile=$(python3 scripts/custom/phone_build_profile.py "${ETA_BUILD_SNAPSHOT:-/workspace/.eta-phone-build-load}")
case "$profile" in
    'idle 2') workers=2; priority=15 ;;
    'gentle 1') workers=1; priority=19 ;;
    *) echo 'Invalid phone build profile' >&2; exit 1 ;;
esac
printf 'Phone build profile=%s workers=%s nice=%s\n' "${profile% *}" "$workers" "$priority"
if command -v ionice >/dev/null && ionice -c 3 true 2>/dev/null; then
    set -- ionice -c 3
else
    set --
fi
exec nice -n "$priority" "$@" "$GRADLE_HOME/bin/gradle" --offline --no-daemon \
    --max-workers="$workers" --no-watch-fs --no-configuration-cache --console=plain \
    '-Dorg.gradle.jvmargs=-Xmx2304m -XX:MaxMetaspaceSize=640m -XX:ActiveProcessorCount=2' \
    -Pkotlin.compiler.execution.strategy=in-process -Pandroid.builder.sdkDownload=false \
    "-Pandroid.aapt2FromMavenOverride=$ETA_AAPT2" -I "$ETA_GRADLE_INIT" :app:assembleRelease
