package dev.mtib.localtranscribe.phone

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.mtib.localtranscribe.core.AppVisibility
import dev.mtib.localtranscribe.core.RecordingController
import dev.mtib.localtranscribe.core.agent.Briefing
import dev.mtib.localtranscribe.core.agent.WeeklyReview
import dev.mtib.localtranscribe.core.analysis.AnalysisQueue
import dev.mtib.localtranscribe.phone.ui.LocalTranscribeTheme

class MainActivity : ComponentActivity() {
    private val openActive = mutableStateOf(false)
    private val startNew = mutableStateOf(false)
    private val openTasks = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent { LocalTranscribeTheme { AppNav(openActive, startNew, openTasks) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.visible = true
        dev.mtib.localtranscribe.core.post.TranscriptionQueue.start(this)
        AnalysisQueue.start(this)
        Briefing.maybeRun(this)
        WeeklyReview.maybeRun(this)
    }

    override fun onStop() {
        AppVisibility.visible = false
        AnalysisQueue.stop()
        super.onStop()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_ACTIVE, false) == true) openActive.value = true
        if (intent?.getBooleanExtra(EXTRA_OPEN_TASKS, false) == true) openTasks.value = true
        if (intent?.action == ACTION_NEW_RECORDING) startNew.value = true
    }

    companion object {
        const val EXTRA_OPEN_ACTIVE = "open_active"
        const val EXTRA_OPEN_TASKS = "open_tasks"
        const val ACTION_NEW_RECORDING = "dev.mtib.localtranscribe.NEW_RECORDING"
    }
}

@Composable
private fun AppNav(
    openActive: MutableState<Boolean>,
    startNew: MutableState<Boolean>,
    openTasks: MutableState<Boolean>,
) {
    val nav = rememberNavController()
    val vm: RecordingsViewModel = viewModel()
    val context = LocalContext.current
    var startDayMode by remember { mutableStateOf(false) }

    fun beginRecording(dayMode: Boolean) {
        RecordingService.start(context, dayMode)
        if (!dayMode) nav.navigate("active")
    }

    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) beginRecording(startDayMode)
        startDayMode = false
    }

    fun requestMicrophonePermission() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    fun hasMicrophonePermission(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    fun onNewRecording() {
        startDayMode = false
        if (hasMicrophonePermission()) beginRecording(false) else requestMicrophonePermission()
    }

    fun onToggleDayMode(enabled: Boolean) {
        RecordingController.setDayMode(context, enabled)
        if (!enabled) {
            RecordingService.stop(context)
            return
        }
        startDayMode = true
        if (hasMicrophonePermission()) beginRecording(true) else requestMicrophonePermission()
    }

    // Notification tap (EXTRA_OPEN_ACTIVE) routes to the active recording screen.
    LaunchedEffect(openActive.value) {
        if (openActive.value) {
            nav.navigate("active")
            openActive.value = false
        }
    }

    // Home-screen shortcut (ACTION_NEW_RECORDING) starts a recording immediately.
    LaunchedEffect(startNew.value) {
        if (startNew.value) {
            onNewRecording()
            startNew.value = false
        }
    }

    // A task reminder opens the task list.
    LaunchedEffect(openTasks.value) {
        if (openTasks.value) {
            nav.navigate("tasks")
            openTasks.value = false
        }
    }

    NavHost(
        navController = nav,
        startDestination = "list",
        enterTransition = { fadeIn(tween(110)) },
        exitTransition = { fadeOut(tween(110)) },
        popEnterTransition = { fadeIn(tween(110)) },
        popExitTransition = { fadeOut(tween(110)) },
    ) {
        composable("list") {
            RecordingListScreen(
                vm = vm,
                onNew = { onNewRecording() },
                onOpen = { id -> nav.navigate("detail/$id") },
                onOpenActive = { nav.navigate("active") },
                onToggleDayMode = { onToggleDayMode(it) },
                onOpenTasks = { nav.navigate("tasks") },
                onOpenSettings = { nav.navigate("settings") },
                onOpenPeople = { nav.navigate("people") },
                onOpenAgent = { nav.navigate("agent") },
            )
        }
        composable("tasks") {
            TasksScreen(vm = vm, onBack = { nav.popBackStack() })
        }
        composable("agent") {
            AgentScreen(
                context = context,
                onOpenSearch = { nav.navigate("ask") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("people") {
            PeopleScreen(
                context = context,
                onOpen = { name ->
                    val encoded = java.net.URLEncoder.encode(name, "UTF-8")
                    nav.navigate("person/$encoded")
                },
                onBack = { nav.popBackStack() },
            )
        }
        composable("person/{name}") { entry ->
            val raw = entry.arguments?.getString("name").orEmpty()
            val name = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            PersonScreen(
                context = context,
                name = name,
                onOpenRecording = { id -> nav.navigate("detail/$id") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("ask") {
            AskScreen(
                context = context,
                onOpen = { id -> nav.navigate("detail/$id") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("settings") {
            SettingsScreen(context = context, onBack = { nav.popBackStack() })
        }
        composable("active") {
            ActiveRecordingScreen(
                onStopped = {
                    vm.refresh()
                    if (!nav.popBackStack("list", inclusive = false)) nav.navigate("list")
                },
            )
        }
        composable("detail/{id}") { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            RecordingDetailScreen(id = id, vm = vm, onBack = { nav.popBackStack() })
        }
    }
}
