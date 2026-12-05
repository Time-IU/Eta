# Restore Android build components

Eta 4.2.0 adds five independent local restore options under Linux Tool Environment → Android build components. Select the matching `.tar` from the supported backup set. The app checks a pinned SHA-256 and never overwrites existing destinations. Keep the original backup outside Eta's private storage; it is not bundled into the APK. The page reports workspace presence rather than claiming an SDK or tool can run on every distribution.

The following command uses the restored directories explicitly, so it does not require a previously populated `~/.gradle`. The verified target is Debian ARM64 (PRoot) with JDK 25; the SDK and executable are not a portable replacement for tools on arbitrary hosts. Run from the Eta project directory in Linux, not the Android host shell:

```sh
w=/workspace
export ANDROID_HOME="$w/eta-sdk-37.2" ANDROID_SDK_ROOT="$w/eta-sdk-37.2"
export GRADLE_USER_HOME="$w/eta-gradle-home-9.9.2"
nice -n 19 "$w/gradle-9.9.2/bin/gradle" --offline --no-daemon \
  --max-workers=1 --no-watch-fs --no-configuration-cache \
  '-Dorg.gradle.jvmargs=-Xmx2304m -XX:MaxMetaspaceSize=640m -XX:ActiveProcessorCount=2' \
  -Pkotlin.compiler.execution.strategy=in-process -Pandroid.builder.sdkDownload=false \
  -Pandroid.aapt2FromMavenOverride="$w/eta-aapt2-arm64/37.0.0/aapt2" \
  -I "$w/eta-offline-deps-9.9.2/foojay-offline.init.gradle" :app:assembleRelease
```

The local Maven snapshot supplies the Foojay plugin artifacts referenced by its init script; the other downloaded build dependencies come from the Gradle cache. Installing `mvn` alone does not supply either. The scope is the pinned build of this source, not every dependency of future versions.
