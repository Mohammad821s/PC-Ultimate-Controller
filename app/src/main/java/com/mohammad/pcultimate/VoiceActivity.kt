package com.mohammad.pcultimate

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect

/** The listening sheet, over whatever is on the screen. Opening it starts listening; leaving it stops. */
class VoiceActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) VoiceTalk.start(this) else {
            Toast.makeText(this, "Allow the microphone to use voice commands", Toast.LENGTH_LONG).show()
            if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PcClient.init(this)
        AppSettings.load(this)
        VoicePrefs.load(this)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            AppTheme {
                LaunchedEffect(VoiceTalk.close) { if (VoiceTalk.close) finish() }
                VoiceSheet(onAgain = { VoiceTalk.start(this) }, onClose = { finish() })
            }
        }
        if (savedInstanceState == null) begin()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        begin()
    }

    private fun begin() {
        if (Prefs.host(this).isBlank() && Prefs.roomId(this).isBlank()) {
            Toast.makeText(this, "Set up your PC first", Toast.LENGTH_LONG).show()
            finish()
        } else if (VoiceTalk.allowed(this)) VoiceTalk.start(this) else ask.launch(Manifest.permission.RECORD_AUDIO)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && VoiceTalk.phase != VoiceTalk.Phase.IDLE) finish()
    }

    override fun onDestroy() {
        VoiceTalk.end(leaving = true)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
    }
}
