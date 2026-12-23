package com.mohammad.pcultimate

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity

/** What was copied on the phone, pasted on the PC. Android shows the clipboard only to the app on screen. */
object PhoneClip {
    /** Not our own private files, whatever another app put on the clipboard or shared. */
    internal fun sendable(u: Uri) = u.scheme == "content" && u.authority?.startsWith("com.mohammad.pcultimate") != true

    fun paste(c: Context) {
        val clip = try { c.getSystemService(ClipboardManager::class.java).primaryClip } catch (e: Exception) { null }
        val items = if (clip == null) emptyList() else (0 until clip.itemCount).map { clip.getItemAt(it) }
        val uris = items.mapNotNull { it.uri }.filter(::sendable)
        if (uris.isNotEmpty()) { SendService.send(c, uris, paste = true); return }
        val text = items.mapNotNull { it.coerceToText(c)?.toString() }.joinToString("\n")
        if (text.isEmpty()) toast(c, "Nothing is copied on this phone") else sendText(c, text, paste = true)
    }

    /** What kind of thing is copied, without reading it (reading makes Android show a notice). */
    fun kind(c: Context): String {
        val d = try { c.getSystemService(ClipboardManager::class.java).primaryClipDescription } catch (e: Exception) { null }
        return when {
            d == null || d.mimeTypeCount == 0 -> ""
            d.hasMimeType("image/*") -> "Picture"
            d.hasMimeType("video/*") -> "Video"
            d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || d.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) -> "Text"
            else -> "File"
        }
    }

    fun sendText(c: Context, text: String, paste: Boolean) {
        when {
            !PcState.connected && BtHid.active && paste -> PcClient.text(text)
            // pasting much later, into whatever is open then, would be worse than not pasting
            !PcState.connected && paste -> toast(c, "Not connected to your PC")
            PcState.connected && !PcState.canFiles -> toast(c, "Update the PC app to paste from the phone")
            else -> PcClient.clip(text, paste)
        }
    }

    private fun toast(c: Context, s: String) = Toast.makeText(c.applicationContext, s, Toast.LENGTH_LONG).show()
}

/** The widget's "Paste to PC". Only this app can start it. */
class PasteActivity : SendActivity()

/** No screen of its own: takes what other apps share, or what is copied when a widget asks for it. */
open class SendActivity : ComponentActivity() {
    private var pasting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PcClient.init(this)
        if (savedInstanceState != null) { finish(); return }
        if (this is PasteActivity) { pasting = true; return } // the clipboard opens once this has focus
        val uris = streams(intent)
        val text = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        if (uris.isNotEmpty()) {
            SendService.send(this, uris, paste = false)
            Toast.makeText(applicationContext, if (uris.size == 1) "Sending to your PC" else "Sending ${uris.size} files to your PC", Toast.LENGTH_SHORT).show()
        } else if (text.isNotEmpty()) {
            PhoneClip.sendText(this, text, paste = false)
        }
        finish()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pasting) { pasting = false; PhoneClip.paste(this); finish() }
    }

    companion object {
        @Suppress("DEPRECATION")
        internal fun streams(i: Intent?): List<Uri> {
            if (i == null) return emptyList()
            val list = when (i.action) {
                Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
                Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                else -> emptyList()
            }
            return list.filter(PhoneClip::sendable)
        }
    }
}
