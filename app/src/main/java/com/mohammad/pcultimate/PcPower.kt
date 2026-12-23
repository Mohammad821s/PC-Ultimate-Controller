package com.mohammad.pcultimate

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * Shutting the PC down (and restart, sleep, lock, screen off).
 *
 * Shut down and restart take two taps: the first arms the button for a few seconds, the second
 * sends it. After that the PC waits a few seconds itself, and the same button cancels.
 * Nothing here is ever queued: a shutdown that arrives late is worse than one that doesn't.
 */
object PcPower {
    /** waiting for the second tap */
    var armed by mutableStateOf("")
        private set
    /** the PC accepted it and is about to do it */
    var going by mutableStateOf("")
        private set

    private const val ARM_MS = 3500L
    private val main = Handler(Looper.getMainLooper())
    private val disarm = Runnable { armed = ""; changed() }
    private val settle = Runnable { going = ""; changed() }
    private var ctx: Context? = null

    fun needsConfirm(action: String) = action == "shutdown" || action == "restart"

    fun tap(c: Context, action: String, confirm: Boolean = needsConfirm(action), toast: Boolean = false) {
        ctx = c.applicationContext
        if (going.isNotEmpty()) { fire("cancel"); return }
        if (confirm && armed != action) {
            armed = action
            main.removeCallbacks(disarm)
            main.postDelayed(disarm, ARM_MS)
            if (!PcClient.connected) PcClient.connect()   // be ready for the second tap
            if (toast) say(if (action == "restart") "Tap again to restart your PC" else "Tap again to shut down your PC")
            changed()
            return
        }
        main.removeCallbacks(disarm)
        armed = ""
        changed()
        fire(action)
    }

    /** Sends it now, or as soon as the connection that is being made is up (8 s at most). */
    private fun fire(action: String, tries: Int = 16) {
        when {
            PcClient.connected && !PcState.canPower -> say("Update the app on your PC first")
            PcClient.connected -> PcClient.sendRaw(JSONObject().put("t", "power").put("a", action))
            tries > 0 -> {
                if (tries == 16) PcClient.connect()
                main.postDelayed({ fire(action, tries - 1) }, 500)
            }
            else -> say("Can't reach your PC")
        }
    }

    /** The PC's answer. Main thread. */
    fun onPcMessage(j: JSONObject) {
        val a = j.optString("a")
        main.removeCallbacks(settle)
        if (!j.optBoolean("ok")) {
            going = ""
            say("Your PC said no: " + j.optString("error").ifBlank { "unknown reason" })
        } else if (a == "cancel") {
            going = ""
            say("Cancelled")
        } else {
            val wait = j.optInt("in")
            going = if (wait > 0) a else ""
            if (wait > 0) main.postDelayed(settle, wait * 1000L)
        }
        changed()
    }

    internal fun reset() { main.removeCallbacks(disarm); main.removeCallbacks(settle); armed = ""; going = "" }

    private fun changed() { ctx?.let { Widgets.refreshSoon(it) } }
    private fun say(text: String) { ctx?.let { Toast.makeText(it, text, Toast.LENGTH_SHORT).show() } }
}
