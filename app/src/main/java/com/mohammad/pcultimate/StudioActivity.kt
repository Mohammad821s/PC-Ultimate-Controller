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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The person's own hand and face gestures: the list, and the editor with the virtual hand and face. */
class StudioActivity : ComponentActivity() {
    private var then: (() -> Unit)? = null
    private var shown by mutableStateOf(true)
    private var edited by mutableStateOf<Gesture?>(null)
    private var builtIn by mutableStateOf<BuiltIn?>(null)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val go = then; then = null
        if (ok) go?.invoke()
        else {
            Toast.makeText(this, "Allow the camera to copy your gesture. You can also shape it by hand", Toast.LENGTH_LONG).show()
            if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onStart() { super.onStart(); shown = true }
    override fun onStop() { shown = false; super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uprightOnPhones()
        PcClient.init(this)
        AppSettings.load(this)
        GestureStore.load(this)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            AppTheme {
                val g = edited; val b = builtIn
                val camera = { go: () -> Unit -> if (CameraService.allowed(this)) go() else { then = go; ask.launch(Manifest.permission.CAMERA) } }
                if (g != null) GestureEditor(g, camera, visible = shown, instead = b) { edited = null; if (b != null && b.id in GestureStore.off) builtIn = null }
                else if (b != null) BuiltInEditor(b, camera, visible = shown, onOwnShape = { edited = it }) { builtIn = null }
                else GestureList(onBack = { finish() }, onOpen = { edited = it }, onBuiltIn = { builtIn = it })
            }
        }
    }
}
