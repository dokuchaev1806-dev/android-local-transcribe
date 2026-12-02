package dev.mtib.localtranscribe

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import dev.mtib.localtranscribe.core.Diag
import dev.mtib.localtranscribe.core.agent.AgentEngine
import dev.mtib.localtranscribe.core.export.ExportWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LocalTranscribeApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Diag.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                RECORDING_CHANNEL_ID,
                getString(R.string.recording_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            val tasks = NotificationChannel(
                TASK_CHANNEL_ID,
                getString(R.string.tasks_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(tasks)
        }
        AgentEngine.init(this)
        scope.launch { runCatching { ExportWriter.exportAll(this@LocalTranscribeApp) } }
    }

    companion object {
        const val RECORDING_CHANNEL_ID = "recording"
        const val TASK_CHANNEL_ID = "tasks"
    }
}
