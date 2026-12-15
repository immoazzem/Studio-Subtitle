package com.studiosubtitle

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import androidx.annotation.RequiresApi
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** One controller for the process; leaving or recreating the Activity does not cancel work. */
class StudioApplication : Application() {
    internal val studio by lazy(LazyThreadSafetyMode.NONE) { StudioViewModel(this) }
}

internal enum class StudioBackgroundKind(val title: String) {
    DOWNLOAD("Studio Subtitle · model download"),
    MEDIA("Studio Subtitle · processing"),
}

internal data class StudioNoticeProgress(val stage: String, val percent: Int?, val active: Boolean)

internal fun studioNoticeProgress(s: StudioState, kind: StudioBackgroundKind): StudioNoticeProgress {
    val active = when (kind) {
        StudioBackgroundKind.DOWNLOAD -> s.downloading
        StudioBackgroundKind.MEDIA -> s.backgroundWork
    }
    val fallback = if (kind == StudioBackgroundKind.DOWNLOAD) "Preparing downloads" else "Preparing media"
    return if (active) StudioNoticeProgress(
        s.stage.ifBlank { fallback },
        s.progress?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)?.times(100)?.roundToInt(),
        true
    ) else StudioNoticeProgress(s.error ?: s.info ?: fallback, null, false)
}

class StudioBackgroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observation: Job? = null
    private val vm get() = (application as StudioApplication).studio
    private val notices get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            if (vm.state.value.backgroundWork) vm.cancel() else stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val kind = if (intent?.action == StudioBackgroundKind.DOWNLOAD.name) StudioBackgroundKind.DOWNLOAD
            else StudioBackgroundKind.MEDIA
        observation?.cancel()
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "Studio job progress", NotificationManager.IMPORTANCE_LOW)
            .apply { description = "Shows model downloads, audio extraction, and transcription progress." })
        val initial = studioNoticeProgress(vm.state.value, kind)
        try {
            val card = notice(kind, initial)
            when {
                Build.VERSION.SDK_INT >= 35 -> startForeground(NOTICE_ID, card,
                    if (kind == StudioBackgroundKind.MEDIA) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                    else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                Build.VERSION.SDK_INT >= 29 -> startForeground(NOTICE_ID, card, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                else -> startForeground(NOTICE_ID, card)
            }
        } catch (_: RuntimeException) {
            _tracking.value = false
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        _tracking.value = initial.active
        observation = scope.launch {
            vm.state.map { studioNoticeProgress(it, kind) }.distinctUntilChanged()
                .collect { p ->
                    if (p.active) post(NOTICE_ID, notice(kind, p))
                    else {
                        _tracking.value = false
                        if (stopSelfResult(startId)) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            if (notices.areNotificationsEnabled() &&
                                (vm.state.value.info != null || vm.state.value.error != null)) {
                                post(RESULT_ID, notice(kind, p))
                            }
                        }
                    }
                }
        }
        return START_NOT_STICKY
    }

    @RequiresApi(35)
    override fun onTimeout(startId: Int, fgsType: Int) {
        observation?.cancel()
        vm.backgroundTimeLimit(fgsType == ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC && !vm.state.value.backgroundWork)
        _tracking.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        _tracking.value = false
        scope.cancel()
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun post(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (notices.areNotificationsEnabled()) notices.notify(id, notification)
    }

    private fun notice(kind: StudioBackgroundKind, progress: StudioNoticeProgress): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_studio_progress)
            .setContentTitle(kind.title)
            .setContentText(progress.percent?.let { "$it% · " + progress.stage } ?: progress.stage)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setOngoing(progress.active)
            .setAutoCancel(!progress.active)
            .setShowWhen(false)
            .apply {
                if (progress.active) {
                    setProgress(100, progress.percent ?: 0, progress.percent == null)
                    if (kind == StudioBackgroundKind.MEDIA) {
                        val cancel = PendingIntent.getService(this@StudioBackgroundService, 1,
                            Intent(this@StudioBackgroundService, StudioBackgroundService::class.java).setAction(ACTION_CANCEL),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                        addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
                    }
                } else setStyle(Notification.BigTextStyle().bigText(progress.stage))
            }.build()
    }

    companion object {
        internal const val CHANNEL = "studio_jobs"
        private const val NOTICE_ID = 31934
        private const val RESULT_ID = 31935
        private const val ACTION_CANCEL = "com.studiosubtitle.CANCEL_JOB"
        private val _tracking = MutableStateFlow(false)
        internal val tracking = _tracking.asStateFlow()

        /** Only invoked by an in-app user action, not a boot receiver or background timer. */
        internal fun show(ctx: Context, kind: StudioBackgroundKind) {
            val intent = Intent(ctx, StudioBackgroundService::class.java).setAction(kind.name)
            runCatching { ctx.startForegroundService(intent) }
        }
    }
}
