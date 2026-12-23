package com.mohammad.pcultimate

import android.content.Intent
import android.net.Uri
import android.os.Looper
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendTest {
    @Test fun longTextKeepsEmoji() {
        val s = "ab😀".repeat(5000)
        val parts = PcClient.splitText(s, 7)
        assertEquals(s, parts.joinToString(""))
        assertTrue(parts.all { it.length <= 7 && !Character.isHighSurrogate(it.last()) })
    }

    @Test fun shareTakesOnlyOtherAppsFiles() {
        val i = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///data/data/com.mohammad.pcultimate/shared_prefs/pc.xml"))
        assertTrue(SendActivity.streams(i).isEmpty())
        i.putExtra(Intent.EXTRA_STREAM, Uri.parse("content://media/1"))
        assertEquals(1, SendActivity.streams(i).size)
    }

    /** Against the real PC server: SEND_E2E=host:port python side running (see pc/test_send_e2e.py). */
    @Test fun sendsToTheServer() {
        val at = System.getenv("SEND_E2E")
        assumeTrue(at != null)
        val c = RuntimeEnvironment.getApplication()
        Prefs.save(c, at!!.substringBefore(':'), at.substringAfter(':').toInt())
        val big = ByteArray(40_000_000).also { Random(1).nextBytes(it) }
        val a = Uri.parse("content://test/a.bin"); val b = Uri.parse("content://test/b.txt"); val gone = Uri.parse("content://test/gone")
        val cr = shadowOf(c.contentResolver)
        cr.registerInputStreamSupplier(a) { ByteArrayInputStream(big) }
        cr.registerInputStreamSupplier(b) { ByteArrayInputStream("hi".toByteArray()) }
        cr.registerInputStreamSupplier(gone) { throw java.io.FileNotFoundException() }
        SendService.send(c, listOf(a, b, gone), paste = true)
        val i = shadowOf(c).nextStartedService
        val s = Robolectric.buildService(SendService::class.java, i).create().startCommand(0, 1)
        val until = System.currentTimeMillis() + 60_000
        while (SendState.result == null && System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        val r = SendState.result
        println("E2E $r")
        s.destroy()
        assertEquals("", r!!.error)
        assertEquals(listOf("a.bin", "b.txt"), r.names)
        assertTrue(r.pasted && r.clipboard)
        assertEquals(1, r.skipped)
    }
}
