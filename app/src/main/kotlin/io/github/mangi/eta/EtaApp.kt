package io.github.mangi.eta

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.Looper
import io.github.mangi.eta.core.CrashRecorder
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AppStrings
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 模块 UI 进程的 Application。
 *
 * 在进程启动时注册 [XposedServiceHelper] 监听器，框架会通过 XposedProvider 推送 binder，
 * 随后 UI 即可拿到 [XposedService] 写入 RemotePreferences，跨进程同步到各 hook 进程。
 */
class EtaApp : Application(), XposedServiceHelper.OnServiceListener {

    /** 仅主进程创建；`:voice` / `:recognition` 等辅助进程保持为 null。 */
    internal var container: AppContainer? = null
        private set

    interface ServiceStateListener {
        fun onServiceStateChanged(service: XposedService?)
    }

    override fun onCreate() {
        super.onCreate()
        AppStrings.init(this)
        // 全量包还原：必须在 Room / DataStore 打开之前把暂存内容覆盖回 dataDir，
        // 否则进程会先读到旧库，还原就等于白做。只在主进程执行，hook 进程不碰数据。
        if (Application.getProcessName() == packageName) {
            runCatching {
                io.github.mangi.eta.data.repository.EtaFullBackupArchive.applyPendingRestore(this)
            }
        }
        Prefs.initLocal(this)
        // 前台判定：审批只在用户不在 App 里时才发通知，在场时会话卡已经在他眼前。
        runCatching { io.github.mangi.eta.core.AppForeground.install(this) }
        // 测试版同意状态：任何进程启动都要能读到，且要在可能拉起服务/任务之前。
        io.github.mangi.eta.data.repository.TestConsentRepository.init(this)
        // 请求快照：只记 system 全文与工具描述，写盘在独立线程，失败不影响对话。
        runCatching { io.github.mangi.eta.agent.model.AgentRequestSnapshot.init(this) }
        // 崩溃留证：任何进程一启动就装好，写入失败也不影响原有崩溃流程。
        runCatching { CrashRecorder.install(this) }
        // 自留日志：任何进程启动就落盘，诊断包不再依赖 logcat 的 2 分钟缓冲。
        runCatching { io.github.mangi.eta.core.EtaTrace.init(this) }
        if (!AppProcessPolicy.shouldInitializeFullRuntime(Application.getProcessName(), packageName)) {
            return
        }
        container = AppContainer(this).also(AppContainer::initialize)
        XposedServiceHelper.registerListener(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            BrowserSessionRegistry.releaseIdlePages()
        }
    }

    override fun onServiceBind(service: XposedService) {
        serviceInstance = service
        Prefs.reconcileVendorAssistantPreferences(service)
        Prefs.reconcileAgentPreferences(service)
        dispatch(service)
    }

    override fun onServiceDied(service: XposedService) {
        // 只有当前持有的 service 死亡时才清空并派发 null；
        // 多 framework 场景下死掉的可能是已被替换的旧实例，无需影响 UI。
        if (serviceInstance === service) {
            serviceInstance = null
            dispatch(null)
        }
    }

    companion object {
        @Volatile
        var serviceInstance: XposedService? = null
            private set

        private val listeners = CopyOnWriteArraySet<ServiceStateListener>()
        private val mainHandler = Handler(Looper.getMainLooper())

        fun addServiceStateListener(listener: ServiceStateListener, notifyImmediately: Boolean) {
            listeners.add(listener)
            if (notifyImmediately) {
                dispatchTo(listener, serviceInstance)
            }
        }

        fun removeServiceStateListener(listener: ServiceStateListener) {
            listeners.remove(listener)
        }

        private fun dispatch(service: XposedService?) {
            listeners.forEach { dispatchTo(it, service) }
        }

        private fun dispatchTo(listener: ServiceStateListener, service: XposedService?) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                listener.onServiceStateChanged(service)
            } else {
                mainHandler.post {
                    if (listeners.contains(listener)) {
                        listener.onServiceStateChanged(service)
                    }
                }
            }
        }
    }
}
