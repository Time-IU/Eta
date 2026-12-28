package io.github.mangi.eta.testsupport

import org.junit.Assume.assumeTrue
import org.junit.runner.notification.RunNotifier
import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner

/** Decide from the resolved runtime distribution, not a platform list from an older version. */
class EtaRobolectricTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun runChild(method: FrameworkMethod, notifier: RunNotifier) {
        val resource = nativeRuntimeResource(System.getProperty("os.name"), System.getProperty("os.arch"))
        assumeTrue(
            "Robolectric native runtime resource unavailable: $resource",
            resource != null && javaClass.classLoader.getResource(resource) != null,
        )
        // A found but unloadable library is a real test failure, not a skip.
        super.runChild(method, notifier)
    }

    private fun nativeRuntimeResource(osName: String?, architecture: String?): String? {
        val os = osName.orEmpty().lowercase()
        val arch = when (architecture.orEmpty().lowercase()) {
            "amd64", "x86_64" -> "x86_64"
            "arm64", "aarch64" -> "aarch64"
            else -> return null
        }
        return when {
            os.contains("linux") -> "native/linux/$arch/librobolectric-nativeruntime.so"
            os.contains("mac") || os.contains("darwin") -> "native/mac/$arch/librobolectric-nativeruntime.dylib"
            os.contains("windows") -> "native/windows/$arch/robolectric-nativeruntime.dll"
            else -> null
        }
    }
}
