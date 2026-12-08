package dev.caraalink.aa

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Taps "Start/Stop head unit server" in Android Auto's own menu, which has no other way in.
 * It only listens to Android Auto's window, and only while a request is waiting.
 */
class AaServerAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastOverflowAt = 0L

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val action = pending ?: return
        if (SystemClock.elapsedRealtime() - pendingAt > TIMEOUT_MS) {
            pending = null
            return
        }
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != AndroidAutoServer.ANDROID_AUTO_PACKAGE) return

        val wanted = if (action == Action.START) START else STOP
        val opposite = if (action == Action.START) STOP else START
        findItem(root, wanted)?.let {
            clickUp(it)
            finish()
            return
        }
        // The menu shows only the opposite item: the server is already in the state we want.
        if (findItem(root, opposite) != null) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            finish()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastOverflowAt > 1500) {
            overflowButton(root)?.let {
                lastOverflowAt = now
                clickUp(it)
            }
        }
    }

    private fun finish() {
        pending = null
        // Give Android Auto a moment to apply it, then return to AA Bridge.
        handler.postDelayed({
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(it) }
            }
        }, 1800)
    }

    private fun findItem(root: AccessibilityNodeInfo, pattern: Regex): AccessibilityNodeInfo? =
        root.findAccessibilityNodeInfosByText("head unit").firstOrNull {
            pattern.containsMatchIn(it.text?.toString().orEmpty())
        }

    /** The three-dot menu: by its label first, then the right-most button in the top bar. */
    private fun overflowButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (label in listOf("More options", "Opsi lainnya", "Opsi lain")) {
            root.findAccessibilityNodeInfosByText(label).firstOrNull()?.let { return it }
        }
        val screen = Rect().also { root.getBoundsInScreen(it) }
        var best: AccessibilityNodeInfo? = null
        var bestRight = -1
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 12) return
            if (n.isClickable) {
                val r = Rect().also { n.getBoundsInScreen(it) }
                if (r.bottom < screen.top + screen.height() * 0.18f && r.right > bestRight) {
                    best = n
                    bestRight = r.right
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return best
    }

    private fun clickUp(node: AccessibilityNodeInfo) {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            n = n.parent
        }
    }

    enum class Action { START, STOP }

    companion object {
        private const val TIMEOUT_MS = 20_000L
        private val START = Regex("(?i)(start|mulai)")
        private val STOP = Regex("(?i)(stop|hentikan|berhenti)")

        @Volatile var pending: Action? = null
        @Volatile var pendingAt = 0L

        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            return manager.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == context.packageName }
        }

        fun request(action: Action) {
            pending = action
            pendingAt = SystemClock.elapsedRealtime()
        }
    }
}
