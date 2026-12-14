package com.mohammad.pcultimate

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

/** A computer seen over Bluetooth. */
data class BtPeer(val address: String, val name: String, val paired: Boolean, val computer: Boolean)

/**
 * The phone as a real Bluetooth keyboard and mouse (HID). Nothing runs on the computer: it sees an ordinary
 * keyboard and mouse, so this works on a Mac, a Windows PC, an iPad or a TV, even at the login screen.
 * While a computer is connected this way, every key, click, move and media button from the app goes here
 * instead of to the PC server.
 */
@SuppressLint("MissingPermission")
object BtHid {
    // ------------------------------------------------------------ state for the UI (main thread)
    var enabled by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var connected by mutableStateOf(false)
        private set
    var hostName by mutableStateOf("")
        private set
    var status by mutableStateOf("Off")
        private set
    var searching by mutableStateOf(false)
        private set
    val peers = mutableStateListOf<BtPeer>()

    /** true when input goes over Bluetooth (read from any thread) */
    @Volatile var active = false
        private set

    private const val ID_KB: Byte = 1
    private const val ID_MOUSE: Byte = 2
    private const val ID_MEDIA: Byte = 3

    // Keyboard (id 1), mouse with wheel and horizontal wheel (id 2), media keys (id 3).
    private val DESCRIPTOR = byteArrayOf(
        0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01, 0x85.toByte(), ID_KB,
        0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(), 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
        0x95.toByte(), 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x03, 0x91.toByte(), 0x01,
        0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x73, 0x05, 0x07, 0x19, 0x00, 0x29, 0x73, 0x81.toByte(), 0x00,
        0xC0.toByte(),

        0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01, 0x85.toByte(), ID_MOUSE,
        0x09, 0x01, 0xA1.toByte(), 0x00,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95.toByte(), 0x03, 0x75, 0x01, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x05, 0x81.toByte(), 0x01,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
        0x15, 0x81.toByte(), 0x25, 0x7F, 0x75, 0x08, 0x95.toByte(), 0x03, 0x81.toByte(), 0x06,
        0x05, 0x0C, 0x0A, 0x38, 0x02, 0x15, 0x81.toByte(), 0x25, 0x7F, 0x75, 0x08, 0x95.toByte(), 0x01, 0x81.toByte(), 0x06,
        0xC0.toByte(), 0xC0.toByte(),

        0x05, 0x0C, 0x09, 0x01, 0xA1.toByte(), 0x01, 0x85.toByte(), ID_MEDIA,
        0x15, 0x00, 0x26, 0xFF.toByte(), 0x03, 0x19, 0x00, 0x2A, 0xFF.toByte(), 0x03,
        0x75, 0x10, 0x95.toByte(), 0x01, 0x81.toByte(), 0x00,
        0xC0.toByte(),
    )

    private val USAGE: Map<String, Int> = HashMap<String, Int>().apply {
        for ((i, c) in ('a'..'z').withIndex()) put(c.toString(), 0x04 + i)
        for (i in 1..9) put(i.toString(), 0x1D + i)
        put("0", 0x27)
        put("enter", 0x28); put("esc", 0x29); put("backspace", 0x2A); put("tab", 0x2B); put("space", 0x2C)
        put("minus", 0x2D); put("equal", 0x2E); put("lbracket", 0x2F); put("rbracket", 0x30); put("backslash", 0x31)
        put("semicolon", 0x33); put("quote", 0x34); put("grave", 0x35); put("comma", 0x36); put("period", 0x37)
        put("slash", 0x38); put("caps", 0x39)
        for (i in 1..12) put("f$i", 0x39 + i)
        put("printscreen", 0x46); put("insert", 0x49); put("home", 0x4A); put("pageup", 0x4B); put("delete", 0x4C)
        put("end", 0x4D); put("pagedown", 0x4E); put("right", 0x4F); put("left", 0x50); put("down", 0x51); put("up", 0x52)
        put("menu", 0x65)
        // a few other names the app uses
        put("return", 0x28); put("escape", 0x29); put("del", 0x4C); put("pgup", 0x4B); put("pgdn", 0x4E)
    }
    private val MOD_BIT = mapOf("ctrl" to 0x01, "shift" to 0x02, "alt" to 0x04, "meta" to 0x08,
        "cmd" to 0x08, "win" to 0x08, "option" to 0x04, "control" to 0x01)
    private val MEDIA = mapOf("playpause" to 0xCD, "next" to 0xB5, "prev" to 0xB6, "stop" to 0xB7,
        "volup" to 0xE9, "voldown" to 0xEA, "mute" to 0xE2)

    private val main = Handler(Looper.getMainLooper())
    private val io = Handler(HandlerThread("bt-hid").apply { start() }.looper)
    private val callbacks = Executors.newSingleThreadExecutor()

    private var app: Context? = null
    private var adapter: BluetoothAdapter? = null
    private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null
    private var pendingBond: String? = null
    private var receiverOn = false

    // what is held down right now
    private var mods = 0
    private val keys = LinkedHashSet<Int>()
    private var buttons = 0

    private fun prefs(c: Context) = c.getSharedPreferences("pc", Context.MODE_PRIVATE)

    fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) arrayOf(
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE
    ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermissions(c: Context) = permissions().all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Called at app start: turns Bluetooth mode back on if it was on. */
    fun init(c: Context) {
        app = c.applicationContext
        if (prefs(c).getBoolean("bt_on", false) && hasPermissions(c)) start(c)
    }

    fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("bt_on", on).apply()
        if (on) start(c) else stop()
    }

    private fun start(c: Context) {
        app = c.applicationContext
        if (hid != null) return
        val a = (c.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (a == null) { setStatus("This phone has no Bluetooth"); return }
        adapter = a
        enabled = true
        if (!a.isEnabled) { setStatus("Turn on Bluetooth on this phone"); }
        else setStatus("Starting…")
        listenForDevices(c)
        a.getProfileProxy(c.applicationContext, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val h = proxy as BluetoothHidDevice
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "PC Ultimate Controller", "Keyboard and touchpad", "PC Ultimate Controller",
                    BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR
                )
                val ok = try { h.registerApp(sdp, null, null, callbacks, hidCallback) } catch (e: Exception) { false }
                if (!ok) setStatus("Bluetooth keyboard mode is busy. Close other keyboard and mouse apps, then turn this off and on")
            }
            override fun onServiceDisconnected(profile: Int) {
                hid = null
                onDisconnected()
                main.post { ready = false }
            }
        }, BluetoothProfile.HID_DEVICE)
    }

    private fun stop() {
        stopSearch()
        try { host?.let { hid?.disconnect(it) } } catch (_: Exception) {}
        try { hid?.unregisterApp() } catch (_: Exception) {}
        hid?.let { try { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) } catch (_: Exception) {} }
        hid = null
        onDisconnected()
        if (receiverOn) { try { app?.unregisterReceiver(receiver) } catch (_: Exception) {}; receiverOn = false }
        main.post { enabled = false; ready = false; status = "Off"; peers.clear() }
    }

    private fun setStatus(s: String) = main.post { status = s }

    private fun onDisconnected() {
        host = null
        active = false
        synchronized(this) { mods = 0; keys.clear(); buttons = 0 }
        main.post { connected = false; hostName = "" }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            main.post { ready = registered }
            if (!registered) {
                if (enabled) setStatus("Bluetooth keyboard mode stopped. Turn it off and on again")
                return
            }
            setStatus("Ready. Pick your computer below")
            // reconnect to the last computer, like a real keyboard does when it wakes up
            val c = app ?: return
            val target = pluggedDevice ?: prefs(c).getString("bt_last", null)?.let { addr ->
                try { adapter?.getRemoteDevice(addr) } catch (_: Exception) { null }
            }
            if (target != null && target.bondState == BluetoothDevice.BOND_BONDED) {
                try { hid?.connect(target) } catch (_: Exception) {}
            }
            refreshPaired()
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTING -> setStatus("Connecting to ${nameOf(device)}…")
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    active = true
                    app?.let { prefs(it).edit().putString("bt_last", device.address).apply() }
                    val n = nameOf(device)
                    main.post { connected = true; hostName = n; status = "Connected to $n" }
                    stopSearch()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == null || host?.address == device.address) {
                        onDisconnected()
                        setStatus("Not connected. Pick your computer below")
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val size = when (id) { ID_KB -> 8; ID_MOUSE -> 5; ID_MEDIA -> 2; else -> 8 }
            try { hid?.replyReport(device, type, id, ByteArray(size)) } catch (_: Exception) {}
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            try { hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) } catch (_: Exception) {}
        }
    }

    private fun nameOf(d: BluetoothDevice): String = try { d.name?.takeIf { it.isNotBlank() } } catch (_: Exception) { null } ?: d.address

    private fun isComputer(d: BluetoothDevice): Boolean = try {
        d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER
    } catch (_: Exception) { false }

    // ------------------------------------------------------------ finding computers

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val d = deviceOf(i) ?: return
                    val name = try { d.name } catch (_: Exception) { null }
                    if (name.isNullOrBlank()) return
                    addPeer(BtPeer(d.address, name, d.bondState == BluetoothDevice.BOND_BONDED, isComputer(d)))
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> main.post { searching = false }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val d = deviceOf(i) ?: return
                    if (d.address != pendingBond) return
                    when (d.bondState) {
                        BluetoothDevice.BOND_BONDED -> { pendingBond = null; try { hid?.connect(d) } catch (_: Exception) {}; refreshPaired() }
                        BluetoothDevice.BOND_NONE -> { pendingBond = null; setStatus("Pairing with ${nameOf(d)} didn't finish. Try again") }
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                    if (s == BluetoothAdapter.STATE_ON && enabled && hid == null) app?.let { start(it) }
                    if (s == BluetoothAdapter.STATE_OFF) { onDisconnected(); setStatus("Turn on Bluetooth on this phone") }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun deviceOf(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    private fun listenForDevices(c: Context) {
        if (receiverOn) return
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) c.applicationContext.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        else c.applicationContext.registerReceiver(receiver, f)
        receiverOn = true
    }

    private fun addPeer(p: BtPeer) = main.post {
        val i = peers.indexOfFirst { it.address == p.address }
        if (i >= 0) peers[i] = p.copy(paired = p.paired || peers[i].paired) else peers.add(p)
        val sorted = peers.sortedWith(compareByDescending<BtPeer> { it.computer }.thenByDescending { it.paired }.thenBy { it.name })
        peers.clear(); peers.addAll(sorted)
    }

    /** Paired computers first, so the usual one is one tap away. */
    fun refreshPaired() {
        val a = adapter ?: return
        try {
            for (d in a.bondedDevices) addPeer(BtPeer(d.address, nameOf(d), true, isComputer(d)))
        } catch (_: Exception) {}
    }

    fun search() {
        val a = adapter ?: return
        refreshPaired()
        try {
            if (a.isDiscovering) a.cancelDiscovery()
            if (a.startDiscovery()) main.post { searching = true }
        } catch (_: Exception) {}
    }

    private fun stopSearch() {
        try { if (adapter?.isDiscovering == true) adapter?.cancelDiscovery() } catch (_: Exception) {}
        main.post { searching = false }
    }

    fun connectTo(address: String) {
        val a = adapter ?: return
        val h = hid ?: run { setStatus("Bluetooth keyboard mode isn't ready yet"); return }
        stopSearch()
        val d = try { a.getRemoteDevice(address) } catch (_: Exception) { return }
        host?.let { if (it.address != address) try { h.disconnect(it) } catch (_: Exception) {} }
        setStatus("Connecting to ${nameOf(d)}…")
        if (d.bondState != BluetoothDevice.BOND_BONDED) {
            pendingBond = address
            if (!d.createBond()) try { h.connect(d) } catch (_: Exception) {}
        } else {
            try { h.connect(d) } catch (_: Exception) {}
        }
    }

    fun disconnect() {
        val d = host ?: return
        try { hid?.disconnect(d) } catch (_: Exception) {}
        app?.let { prefs(it).edit().remove("bt_last").apply() }
    }

    // ------------------------------------------------------------ sending

    private fun report(id: Byte, data: ByteArray) {
        val d = host ?: return
        try { hid?.sendReport(d, id.toInt(), data) } catch (_: Exception) {}
    }

    private fun kbReport() {
        val b = ByteArray(8)
        b[0] = mods.toByte()
        keys.take(6).forEachIndexed { i, k -> b[2 + i] = k.toByte() }
        report(ID_KB, b)
    }

    /** Runs on the Bluetooth thread, in order. */
    private fun post(block: () -> Unit) { io.post(block) }

    private fun pause() = try { Thread.sleep(8) } catch (_: InterruptedException) {}

    fun keyDown(name: String) = post {
        synchronized(this) {
            val n = name.lowercase()
            MOD_BIT[n]?.let { mods = mods or it } ?: USAGE[n]?.let { keys.add(it) } ?: return@post
            kbReport()
        }
    }

    fun keyUp(name: String) = post {
        synchronized(this) {
            val n = name.lowercase()
            MOD_BIT[n]?.let { mods = mods and it.inv() } ?: USAGE[n]?.let { keys.remove(it) } ?: return@post
            kbReport()
        }
    }

    /** Presses the keys in order, then lets them all go: Ctrl+C. */
    fun combo(list: List<String>) = post {
        synchronized(this) {
            val pressedMods = list.mapNotNull { MOD_BIT[it.lowercase()] }.fold(0) { a, b -> a or b }
            val pressedKeys = list.mapNotNull { n -> if (MOD_BIT.containsKey(n.lowercase())) null else USAGE[n.lowercase()] }
            if (pressedMods == 0 && pressedKeys.isEmpty()) return@post
            val oldMods = mods
            mods = mods or pressedMods
            if (pressedMods != 0) { kbReport(); pause() }
            keys.addAll(pressedKeys); kbReport(); pause()
            keys.removeAll(pressedKeys.toSet()); kbReport()
            if (pressedMods != 0) { pause(); mods = oldMods; kbReport() }
            pause()
        }
    }

    fun key(name: String) = combo(listOf(name))

    /** Types text by pressing the key for each character. */
    fun text(s: String, keysFor: (Char) -> List<String>?) {
        for (c in s) keysFor(c)?.let { combo(it) }
    }

    fun releaseAll() = post {
        synchronized(this) {
            mods = 0; keys.clear(); kbReport()
            if (buttons != 0) { buttons = 0; mouseReport(0, 0, 0, 0) }
        }
    }

    private fun mouseReport(dx: Int, dy: Int, wheel: Int, pan: Int) {
        report(ID_MOUSE, byteArrayOf(buttons.toByte(), dx.toByte(), dy.toByte(), wheel.toByte(), pan.toByte()))
    }

    fun move(dx: Int, dy: Int) = post {
        var x = dx; var y = dy
        while (x != 0 || y != 0) {
            val sx = x.coerceIn(-127, 127); val sy = y.coerceIn(-127, 127)
            mouseReport(sx, sy, 0, 0)
            x -= sx; y -= sy
        }
    }

    fun scroll(steps: Int) = post { mouseReport(0, 0, steps.coerceIn(-127, 127), 0) }

    private fun buttonBit(b: String) = when (b) { "right" -> 2; "middle" -> 4; else -> 1 }

    fun button(b: String, down: Boolean) = post {
        buttons = if (down) buttons or buttonBit(b) else buttons and buttonBit(b).inv()
        mouseReport(0, 0, 0, 0)
    }

    fun click(b: String) = post {
        buttons = buttons or buttonBit(b); mouseReport(0, 0, 0, 0); pause()
        buttons = buttons and buttonBit(b).inv(); mouseReport(0, 0, 0, 0)
    }

    /** Media and volume keys; seeking and full screen are ordinary keys. */
    fun media(action: String) {
        when (val u = MEDIA[action]) {
            null -> key(if (action == "fullscreen") "f" else action)
            else -> post {
                report(ID_MEDIA, byteArrayOf((u and 0xFF).toByte(), (u shr 8).toByte()))
                pause()
                report(ID_MEDIA, byteArrayOf(0, 0))
            }
        }
    }
}
