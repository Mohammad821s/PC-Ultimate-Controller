package com.mohammad.pcultimate

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

sealed class Screen {
    data object Home : Screen()
    data object Settings : Screen()
    data object Voice : Screen()
    data object Play : Screen()
    data object Remote : Screen()
    data class Editor(val shortcut: Shortcut?) : Screen()
}

class MainActivity : ComponentActivity(), PcClient.Listener {
    private var go by mutableStateOf<Screen?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PcClient.init(this)
        AppSettings.load(this)
        enableEdgeToEdge()
        Updater.cleanup(this)
        PcWaker.load(this)
        BtHid.init(this)
        if (intent?.getBooleanExtra(Updater.EXTRA_OPEN, false) == true) Updater.dismissed = false

        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        startForegroundService(PcService.intent(this, PcService.ACTION_START))

        PcPlay.load(this)
        if (savedInstanceState == null) wantsPlay(intent)
        val firstRun = Prefs.host(this).isBlank()
        setContent {
            AppTheme {
                var screen by remember { mutableStateOf<Screen>(if (firstRun) Screen.Settings else Screen.Home) }
                androidx.compose.runtime.LaunchedEffect(go) { go?.let { screen = it; go = null } }
                BackHandler(enabled = screen != Screen.Home) { screen = if (screen == Screen.Voice) Screen.Settings else Screen.Home }
                AnimatedContent(
                    targetState = screen,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                    label = "screen"
                ) { s ->
                    when (s) {
                        Screen.Home -> HomeScreen(
                            onSettings = { screen = Screen.Settings },
                            onAddShortcut = { screen = Screen.Editor(null) },
                            onEditShortcut = { screen = Screen.Editor(it) },
                            onFloating = { openFloating() },
                            onConnect = { screen = Screen.Settings },
                            onScreen = { startActivity(Intent(this@MainActivity, StreamActivity::class.java)) },
                            onPlay = { screen = Screen.Play },
                            onRemote = { screen = Screen.Remote },
                        )
                        Screen.Settings -> SettingsScreen(onBack = { screen = Screen.Home }, onVoice = { screen = Screen.Voice })
                        Screen.Remote -> RemoteScreen(onBack = { screen = Screen.Home })
                        Screen.Play -> PlayScreen(onBack = { screen = Screen.Home })
                        Screen.Voice -> VoiceScreen(onBack = { screen = Screen.Settings })
                        is Screen.Editor -> EditorScreen(s.shortcut, onDone = { screen = Screen.Home })
                    }
                }
                HomeLink.question?.let { PairDialog(it) }
                if (Updater.available != null && !Updater.dismissed && HomeLink.question == null) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { if (Updater.progress == null) Updater.dismissed = true },
                        title = { androidx.compose.material3.Text("Update available") },
                        text = { UpdatePanel() },
                        confirmButton = {},
                        dismissButton = {
                            if (Updater.progress == null) androidx.compose.material3.TextButton(onClick = { Updater.dismissed = true }) {
                                androidx.compose.material3.Text("Later")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PcClient.listeners.add(this)
        if (!PcClient.connected) PcClient.connect()
        Updater.check(this)
        // the stream asked to come back with lighter settings; give the old one a moment to close
        if (PcPlay.again) { PcPlay.again = false; window.decorView.postDelayed({ if (!isFinishing) PcPlay.start(this) }, 900) }
    }

    /** From the launcher shortcut or a widget: straight to playing. */
    private fun wantsPlay(i: Intent?) {
        if (i?.action != ACTION_PLAY) return
        go = Screen.Play
        window.decorView.postDelayed({ if (!isFinishing) PcPlay.start(this) }, 1200)   // the connection to the PC comes up meanwhile
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        wantsPlay(intent)
        if (intent.getBooleanExtra(Updater.EXTRA_OPEN, false)) { Updater.dismissed = false; Updater.check(this, force = true) }
    }

    override fun onPause() {
        PcClient.listeners.remove(this)
        super.onPause()
    }

    companion object {
        const val ACTION_PLAY = "com.mohammad.pcultimate.PLAY"
        fun play(c: android.content.Context): Intent = Intent(c, MainActivity::class.java).setAction(ACTION_PLAY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun openFloating() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow \"Appear on top\" for PC Ultimate Controller, then come back", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        startForegroundService(PcService.intent(this, PcService.ACTION_TOUCHPAD))
        moveTaskToBack(true)
    }
}
