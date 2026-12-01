package dev.mtib.localtranscribe.phone

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import dev.mtib.localtranscribe.LocalTranscribeApp
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.RecordingController
import dev.mtib.localtranscribe.core.audio.PhoneAudioSource
import dev.mtib.localtranscribe.phone.ui.formatDuration
import dev.mtib.localtranscribe.phone.ui.formatDurationHms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hosts microphone recording as a foreground service so capture survives screen-off or another app
 * (e.g. a projected car UI) taking over. The notification shows live status and a Stop action so a
 * recording can be monitored and stopped without returning to the app. In day mode the service keeps
 * itself alive across chunk rollovers and restarts capture if the system kills the process.
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockUntil = 0L
    private var statusLoop: Job? = null
    private var finishing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            if (RecordingController.storedDayMode(this)) startRecording(true) else finishService()
        } else when (intent.action) {
            ACTION_START -> startRecording(intent.getBooleanExtra(EXTRA_DAY_MODE, false))
            ACTION_STOP -> stopRecording()
        }
        return if (RecordingController.dayMode.value) START_STICKY else START_NOT_STICKY
    }

    private fun startRecording(dayMode: Boolean) {
        if (dayMode) RecordingController.setDayMode(this, true)
        startForegroundCompat(buildNotification(getString(R.string.state_starting)))
        acquireWakeLock()
        scope.launch {
            RecordingController.start(this@RecordingService, { PhoneAudioSource(applicationContext) }, "phone")
        }
        if (statusLoop?.isActive == true) return
        statusLoop = scope.launch {
            val manager = getSystemService(NotificationManager::class.java)
            var idleTicks = 0
            while (true) {
                acquireWakeLock()
                manager.notify(NOTIF_ID, buildNotification(statusText()))
                RecordingWidgetProvider.update(this@RecordingService)
                val idle = !RecordingController.isRecording.value &&
                    !RecordingController.isPreparing.value &&
                    !RecordingController.isFinalizing.value &&
                    !RecordingController.isRollingOver.value
                idleTicks = if (idle) idleTicks + 1 else 0
                if (RecordingController.dayMode.value && idleTicks >= 3) {
                    RecordingController.setDayMode(this@RecordingService, false)
                    finishService()
                    break
                }
                delay(1000)
            }
        }
    }

    private fun statusText(): String {
        if (RecordingController.isPreparing.value) return getString(R.string.state_loading_model)
        val elapsed = formatDuration(RecordingController.elapsedMs.value)
        val committed = RecordingController.committed.value.trim()
        val pending = RecordingController.pending.value
        val snippet = when {
            committed.isNotEmpty() -> committed.takeLast(80) + if (pending) " …" else ""
            pending -> getString(R.string.state_listening)
            else -> "…"
        }
        val line = "$elapsed  •  $snippet"
        if (!RecordingController.dayMode.value) return line
        val total = formatDurationHms(RecordingController.todayTotalMs.value)
        return getString(R.string.day_total, total) + "\n" + line
    }

    private fun stopRecording() {
        RecordingController.setDayMode(this, false)
        RecordingController.launchStop { finishService() }
    }

    private fun finishService() {
        if (finishing) return
        finishing = true
        releaseWakeLock()
        RecordingWidgetProvider.update(this)
        stopForegroundCompat()
        stopSelf()
    }

    private fun buildNotification(text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_ACTIVE, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, LocalTranscribeApp.RECORDING_CHANNEL_ID)
            .setContentTitle(
                getString(
                    if (RecordingController.dayMode.value) R.string.state_recording_day
                    else R.string.state_recording,
                ),
            )
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .build()
    }

    /** Holds and renews the partial wakelock in [WAKE_LOCK_MS] slices so a whole day stays awake. */
    private fun acquireWakeLock() {
        val now = System.currentTimeMillis()
        if (wakeLock?.isHeld == true && now < wakeLockUntil - WAKE_LOCK_RENEW_BEFORE_MS) return
        val pm = getSystemService(PowerManager::class.java)
        val lock = wakeLock ?: pm
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocalTranscribe::recording")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        if (lock.isHeld) lock.release()
        lock.acquire(WAKE_LOCK_MS)
        wakeLockUntil = now + WAKE_LOCK_MS
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION") stopForeground(true)
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 1
        private const val WAKE_LOCK_MS = 10L * 60 * 1000
        private const val WAKE_LOCK_RENEW_BEFORE_MS = 60L * 1000
        const val ACTION_START = "dev.mtib.localtranscribe.START"
        const val ACTION_STOP = "dev.mtib.localtranscribe.STOP"
        const val EXTRA_DAY_MODE = "day_mode"

        fun start(context: Context, dayMode: Boolean = false) {
            context.startForegroundService(
                Intent(context, RecordingService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_DAY_MODE, dayMode),
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, RecordingService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
