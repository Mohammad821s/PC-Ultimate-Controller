package com.mohammad.pcultimate

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** Knows whether any of the app's screens can be seen, and tells the camera when the last one is left. */
class App : Application() {
    private val main = Handler(Looper.getMainLooper())
    // going from one screen of the app to another isn't leaving
    private val left = Runnable { if (visible == 0) CameraService.instance?.leftApp() }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                visible++
                main.removeCallbacks(left)
                CameraService.instance?.cameBack()
            }
            override fun onActivityStopped(a: Activity) {
                visible = (visible - 1).coerceAtLeast(0)
                if (visible == 0 && !a.isChangingConfigurations) { main.removeCallbacks(left); main.postDelayed(left, 700) }
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    companion object {
        /** screens of the app that are on the display now */
        var visible = 0
            private set
    }
}
