package com.mohammad.pcultimate

import android.content.Context

/** The PC's monitor, switched off and on over its cable while the PC keeps running. Mouse moves don't wake it. */
object PcMonitor {
    fun set(c: Context, on: Boolean) = PcPower.tap(c, if (on) "monitor_on" else "monitor_off", confirm = false)
}
