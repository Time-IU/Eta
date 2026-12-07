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

## 手机前台优先的离线构建

构建前在 Android 宿主运行 `sh scripts/custom/sample_phone_build_load.sh <快照的宿主路径>`，然后在映射的 Linux 工作区运行 `sh scripts/custom/build_phone_offline_release.sh`。通过 `ETA_BUILD_SNAPSHOT` 传入同一文件的 Linux 路径（建议放在源码目录之外），并设置 `GRADLE_HOME`、`GRADLE_USER_HOME`、`ANDROID_HOME`、`ETA_AAPT2`、`ETA_GRADLE_INIT` 为已验证的本地离线组件路径。不要使用未经核对的快照来启用加速。

快照只在 30 秒内有效。亮屏、温控等级超过 1、负载偏高、可用内存不足 5 GiB 或信号无法读取时，一律以单 worker、nice +19 构建；仅在息屏/低负载且资源有余量时允许双 worker，仍保留 nice +15，两档都尝试使用 idle I/O 优先级。此策略不改手机全局调度或频率。档位在每次构建启动时确定，不承诺在同一 Gradle 进程内热切换 worker，也不以暂停或重启构建来换档。是否影响抖音、网页、酷安等前台操作，须结合真机体验或帧数据另行核验。
