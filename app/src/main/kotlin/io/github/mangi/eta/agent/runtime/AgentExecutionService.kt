package io.github.mangi.eta.agent.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.overlay.AgentOverlayStatus
import io.github.mangi.eta.agent.overlay.localizedText
import io.github.mangi.eta.agent.terminal.LinuxInstallRunner
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.ui.MainActivity
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** 只在用户任务存活期间持有前台执行生命周期；进程被系统停止后不重放任务。 */
internal class AgentExecutionService : Service() {
    private val stopQueue = ExecutionStopQueue { failure ->
        AndroidAgentLogger.warn("Execution task stop failed: type=${failure.safeLogType()}")
    }
    private val owner = ownerSequence.incrementAndGet()
    @Volatile private var foregroundActive = false
    private var retiring = false
    private var cachedLargeIcon: Icon? = null
    @Volatile private var startRejected = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        leases.attachOwner(owner)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.execution_channel), NotificationManager.IMPORTANCE_LOW),
        )
        ensureForeground()
    }

    private fun ensureForeground() {
        if (foregroundActive || startRejected) return
        leases.attachOwner(owner)
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            foregroundActive = true
        } catch (failure: RuntimeException) {
            startRejected = true
            AndroidAgentLogger.warn("Execution service foreground failed: type=${failure.safeLogType()}")
            stopTasks(startFailed = true)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTasks()
        } else {
            ensureForeground()
            refreshNotification()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val wasCurrent = instance === this
        if (wasCurrent) instance = null
        cachedLargeIcon = null
        foregroundActive = false
        retiring = true
        // Drain a notify already inside Binder before final cleanup. Never remove a successor's
        // card deliberately; if a successor starts during this Binder call, its queued snapshot
        // follows this cancellation on the same worker and restores the current owner's notice.
        if (wasCurrent) notificationWork.cancel(NOTIFICATION_ID) {
            if (instance == null) {
                val manager = applicationContext.getSystemService(NotificationManager::class.java)
                manager.cancel(NOTIFICATION_ID)
            }
        }
        // 销毁时同样收回本服务拥有的任务。回收在独立有界工作线程上完成，不阻塞 Main。
        stopQueue.close(leases.drainOwner(owner))
        super.onDestroy()
    }

    private fun stopTasks(startFailed: Boolean = false) {
        val callbacks = leases.drain(startFailed)
        stopQueue.submit(callbacks) {
            mainHandler.post { if (instance === this) refreshNotification() }
        }
    }

    private fun refreshNotification() {
        if (retiring) return
        if (leases.count() == 0) {
            // Fence all in-flight ordinary notify calls BEFORE removing the foreground notice.
            // While retiring, new starts only update lease/state; the continuation rechecks them.
            retiring = true
            notificationWork.cancel(NOTIFICATION_ID) {
                mainHandler.post {
                    if (instance !== this) return@post
                    retiring = false
                    if (leases.closeOwnerIfIdle(owner)) {
                        foregroundActive = false
                        // Required FGS lifecycle remains on main, not an ordinary queued cancel.
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        refreshNotification()
                    }
                }
            }
        } else if (foregroundActive) {
            val snapshot = notification()
            notificationWork.publish(NOTIFICATION_ID) {
                if (instance === this && foregroundActive) {
                    val manager = getSystemService(NotificationManager::class.java)
                    manager.notify(NOTIFICATION_ID, snapshot)
                }
            }
        }
    }

    private fun notification(): Notification {
        val status = runStatus
        val conversationIdSnapshot = currentConversationId
        val archivedSourceSnapshot = currentArchivedSource
        val archivedKeySnapshot = currentArchivedKey
        val startedAtSnapshot = currentStartedAtEpochMs

        val openIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply {
                when {
                    conversationIdSnapshot.isNotBlank() -> {
                        action = MainActivity.ACTION_OPEN_CONVERSATION_ID
                        putExtra(MainActivity.EXTRA_CONVERSATION_ID, conversationIdSnapshot)
                    }
                    archivedSourceSnapshot.isNotBlank() && archivedKeySnapshot.isNotBlank() -> {
                        action = MainActivity.ACTION_OPEN_ARCHIVED_CONVERSATION
                        putExtra(MainActivity.EXTRA_HANDOFF_SOURCE, archivedSourceSnapshot)
                        putExtra(MainActivity.EXTRA_CONVERSATION_KEY, archivedKeySnapshot)
                    }
                    LinuxInstallRunner.busy -> action = MainActivity.ACTION_OPEN_LINUX_ENVIRONMENT
                }
            }
        val open = PendingIntent.getActivity(
            this, if (openIntent.action == null) 0 else 2, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AgentExecutionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val taskCount = if (activeRunCount > 0) activeRunCount else leases.count()
        val headline = executionHeadline(this, status, taskCount)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(BRAND_COLOR)
            .setContentTitle(headline)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (status != null) {
            builder
                .addAction(Notification.Action.Builder(null, getString(R.string.execution_action_open), open).build())
                .addAction(Notification.Action.Builder(null, getString(R.string.execution_action_stop), stop).build())
        } else {
            builder
                .setContentText(resources.getQuantityString(R.plurals.execution_summary, taskCount, taskCount))
                .addAction(Notification.Action.Builder(null, getString(R.string.execution_stop), stop).build())
        }

        // 只有 Agent run 在跑、且当前未由 GUI 悬浮窗接管顶部视觉位时才申请提升为 Live Update；
        // GUI 运行或虚拟屏微缩镜显示期间退回普通前台通知，避免顶部同时出现两个胶囊冲突。
        if (status != null && !suppressLiveUpdate && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            FluidNotificationPolicy.allowsFluid()
        ) {
            builder.setStyle(Notification.BigTextStyle().bigText(""))
            // Conversation cards retain the existing minimal layout; the generic card can show the launcher icon.
            if (openIntent.action == null) launcherLargeIcon()?.let(builder::setLargeIcon)
            if (startedAtSnapshot > 0L) {
                builder
                    .setWhen(startedAtSnapshot)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
            }
            val shortText = status.shortText()
            try {
                LiveUpdateContract.request(builder, shortText, true)
            } catch (_: NoSuchMethodError) {
                // API 36 platforms without the newer promotion methods still read the standard extra.
                builder.setShortCriticalText(shortText)
                builder.extras.putBoolean("android.requestPromotedOngoing", true)
            }
        } else if (status != null) {
            builder.setContentText(resources.getQuantityString(R.plurals.execution_summary, taskCount, taskCount))
        }
        return builder.build()
    }

    private fun launcherLargeIcon(): Icon? {
        cachedLargeIcon?.let { return it }
        val foreground = getDrawable(R.drawable.ic_launcher_foreground) ?: return null
        val sizePx = (resources.displayMetrics.density * LARGE_ICON_DP).roundToInt().coerceIn(96, 192)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        // AdaptiveIcon 前景画布为 108dp，中间 72dp 对应桌面视口；外扩 1/4 边距使大图标与桌面构图一致。
        val inset = sizePx / 4
        foreground.setBounds(-inset, -inset, sizePx + inset, sizePx + inset)
        foreground.draw(canvas)
        return Icon.createWithBitmap(bitmap).also { cachedLargeIcon = it }
    }

    /** 状态栏胶囊约 7 个字符可完整显示；更长时只取动作，具体目标留在应用内。 */
    private fun AgentOverlayStatus.shortText(): String = when (this) {
        is AgentOverlayStatus.RunningTool, is AgentOverlayStatus.HostedToolRunning -> getString(R.string.execution_chip_running)
        AgentOverlayStatus.Paused -> getString(R.string.overlay_paused)
        AgentOverlayStatus.Stopping -> getString(R.string.overlay_stopping)
        AgentOverlayStatus.GeneratingAnswer -> getString(R.string.execution_chip_answering)
        else -> getString(R.string.overlay_reasoning)
    }

    companion object {
        private const val CHANNEL = "eta_execution"
        private const val NOTIFICATION_ID = 1107
        private const val ACTION_STOP = "io.github.mangi.eta.action.STOP_USER_EXECUTION"
        private const val BRAND_COLOR = 0xFF4285F4.toInt()
        private const val LARGE_ICON_DP = 48f
        private val leases = ExecutionLeaseRegistry(TaskCpuWakeLock::updateLeases)
        // Separate single-key mailbox: progress notification floods cannot consume this stop fence.
        private val notificationWork = CoalescingWorkQueue<Int>(capacity = 1, onFailure = { failure ->
            AndroidAgentLogger.warn("Execution notification failed: type=${failure.safeLogType()}")
        })
        private val ownerSequence = AtomicLong()
        private val mainHandler = Handler(Looper.getMainLooper())
        @Volatile private var instance: AgentExecutionService? = null
        private var runStatus: AgentOverlayStatus? = null
        private var activeRunCount = 0
        private var currentConversationId: String = ""
        private var currentArchivedSource: String = ""
        private var currentArchivedKey: String = ""
        private var currentStartedAtEpochMs: Long = 0L
        private var suppressLiveUpdate: Boolean = false
        private var publishedSignature: String? = null

        /**
         * Agent run 的当前状态，供通知与状态栏胶囊展示；null 表示没有 Agent run 在跑。
         * 只在离散展示字段变化时刷新通知，避免流式事件把通知更新频率推到系统限流。
         */
        fun updateRunStatus(
            context: Context,
            status: AgentOverlayStatus?,
            activeRunCount: Int,
            conversationId: String = "",
            archivedSource: String = "",
            archivedKey: String = "",
            startedAtEpochMs: Long = 0L,
            suppressLiveUpdate: Boolean = false,
            cpuActiveRunCount: Int = activeRunCount,
        ) {
            mainHandler.post {
                runStatus = status
                this.activeRunCount = activeRunCount
                currentConversationId = conversationId
                currentArchivedSource = archivedSource
                currentArchivedKey = archivedKey
                currentStartedAtEpochMs = startedAtEpochMs
                this.suppressLiveUpdate = suppressLiveUpdate
                TaskCpuWakeLock.updateRuns(context, cpuActiveRunCount)
                val count = if (activeRunCount > 0) activeRunCount else leases.count()
                val headline = executionHeadline(context, status, count)
                val signature = listOf(
                    headline, conversationId, archivedSource, archivedKey, count, status?.let { instance?.run { it.shortText() } },
                    startedAtEpochMs, suppressLiveUpdate, LinuxInstallRunner.busy,
                ).joinToString("|")
                if (signature == publishedSignature) return@post
                publishedSignature = signature
                instance?.takeIf { it.foregroundActive }?.refreshNotification()
            }
        }

        fun refreshFluidPolicy() {
            mainHandler.post { instance?.refreshNotification() }
        }

        private fun executionHeadline(
            context: Context,
            status: AgentOverlayStatus?,
            taskCount: Int,
        ): String {
            if (status == null) return context.getString(R.string.execution_title)
            val statusLabel = status.localizedText(context.resources)
            return if (taskCount > 1) "$statusLabel · $taskCount" else statusLabel
        }

        /** 必须从有效的用户入口取得引用，再创建会话或子进程；失败时调用方不启动任务。 */
        fun acquire(
            context: Context,
            id: String,
            allowBoundFallback: Boolean = false,
            keepCpuAwake: Boolean = false,
            onStop: () -> Unit,
        ): Boolean {
            if (instance?.startRejected == true) return false
            TaskCpuWakeLock.initialize(context)
            if (!leases.acquire(id, allowBoundFallback, keepCpuAwake, onStop)) return true
            return try {
                context.applicationContext.startForegroundService(Intent(context, AgentExecutionService::class.java))
                true
            } catch (failure: RuntimeException) {
                leases.release(id)
                AndroidAgentLogger.warn("Execution service start rejected: type=${failure.safeLogType()}")
                false
            }
        }

        fun release(id: String) {
            leases.release(id)
            mainHandler.post { instance?.refreshNotification() }
        }
    }
}
