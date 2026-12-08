package dev.caraalink.aa

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import dev.caraalink.settings.AppSettings

/**
 * When the car goes away for good (ignition off, head unit off) the head unit server is switched off too.
 * Lives outside the foreground service, which stops itself 30 s after the cable is gone.
 */
object AaServerAutoStop {
    private const val GRACE_MS = 45_000L
    private val handler = Handler(Looper.getMainLooper())
    private var wasConnected = false
    private var appContext: Context? = null

    private val check = Runnable {
        val context = appContext ?: return@Runnable
        if (!AppSettings.autoServer(context)) return@Runnable
        Thread {
            if (AndroidAutoServer.isRunning()) handler.post { stop(context) }
        }.start()
    }

    fun onCarState(context: Context, connected: Boolean) {
        appContext = context.applicationContext
        if (connected == wasConnected) return
        wasConnected = connected
        if (connected) {
            handler.removeCallbacks(check)
            AndroidAutoServer.cancelStopNotice(context)
        } else {
            handler.postDelayed(check, GRACE_MS)
        }
    }

    private fun stop(context: Context) {
        val screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive == true
        if (screenOn && AaServerAccessibilityService.isEnabled(context)) {
            AndroidAutoServer.request(context, start = false)
        } else {
            // The screen is off in the pocket, so Android Auto's menu can't be tapped now.
            AndroidAutoServer.notifyStopServer(context)
        }
    }
}
