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
    @Volatile private var startRejected = false
    private var cachedLargeIcon: Icon? = null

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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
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
        // 正在装 Linux 工具时，点击通知直接落到 Linux 工具环境页，而不是停在首页。
        val openIntent = Intent(this, MainActivity::class.java)
        if (io.github.mangi.eta.agent.terminal.LinuxInstallRunner.busy) {
            openIntent.action = MainActivity.ACTION_OPEN_LINUX_ENVIRONMENT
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
        val contentText = executionText(this, status, taskCount)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(BRAND_COLOR)
            .setContentTitle(getString(R.string.execution_title))
            .setContentText(contentText)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.execution_stop), stop).build())
        // 只有 Agent run 在跑时才申请提升为 Live Update；终端会话、Linux 启动等长驻任务不属于"正在进行、需要持续关注"的活动。
        if (status != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && FluidNotificationPolicy.allowsFluid()) {
            // 不使用无进度的 ProgressStyle，避免 Live Update 卡片渲染出空进度白条；改用 BigTextStyle 并附上桌面同款图标作为视觉锚点。
            builder
                .setStyle(Notification.BigTextStyle().bigText(contentText))
                .setShortCriticalText(status.shortText())
            launcherLargeIcon()?.let(builder::setLargeIcon)
            LiveUpdateContract.request(builder, status.shortText(), true)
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

    /** 状态栏胶囊约 7 个字符可完整显示；更长时只取动作，工具名留在展开态。 */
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
        private var publishedStatusText: String? = null

        /**
         * Agent run 的当前状态，供通知与状态栏胶囊展示；null 表示没有 Agent run 在跑。
         * 只在显示文字变化时刷新通知，避免流式事件把通知更新频率推到系统限流。
         */
        fun updateRunStatus(context: Context, status: AgentOverlayStatus?, activeRunCount: Int) {
            mainHandler.post {
                runStatus = status
                this.activeRunCount = activeRunCount
                TaskCpuWakeLock.updateRuns(context, activeRunCount)
                val count = if (activeRunCount > 0) activeRunCount else leases.count()
                val text = executionText(context, status, count)
                if (text == publishedStatusText) return@post
                publishedStatusText = text
                instance?.takeIf { it.foregroundActive }?.refreshNotification()
            }
        }

        private fun executionText(context: Context, status: AgentOverlayStatus?, taskCount: Int): String {
            val summary = context.resources.getQuantityString(R.plurals.execution_summary, taskCount, taskCount)
            return when {
                status == null -> summary
                taskCount <= 1 -> status.localizedText(context.resources)
                else -> "$summary · ${status.localizedText(context.resources)}"
            }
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
