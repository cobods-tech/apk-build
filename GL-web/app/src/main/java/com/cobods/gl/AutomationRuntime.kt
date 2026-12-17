package com.cobods.gl

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Per-channel policy hook for when the user dismisses the 10% blue interaction shield
 * via the top-right circular × button.
 *
 * Future channels (Netflix, Disney+, HBO, YouTube, Amazon, etc.) can plug in their own
 * behavior without modifying the shared browser preview or bottom progress panel.
 */
enum class ShieldUnlockBehavior {
    /** Default: only hide the shield and unlock manual touch interaction inside the WebView. */
    UNLOCK_ONLY,
    /** Reserved hook: pause the channel's automation flow after manual unlock. */
    PAUSE_TASK,
    /** Reserved hook: keep the WebView alive and skip automatic teardown after manual unlock. */
    CANCEL_DESTROY
}

interface AutomationShieldListener {
    /** Called when the user taps the top-right circular × button to unlock browser control. */
    fun onManualUnlock(session: AutomationSession) {}
}

class AutomationSession(
    val channel: String,
    val accountName: String,
    val webView: WebView,
    val unlockBehavior: ShieldUnlockBehavior = ShieldUnlockBehavior.UNLOCK_ONLY,
    val listener: AutomationShieldListener? = null,
    @Volatile var shieldActive: Boolean = true
)

/**
 * Shared automation progress bus & live browser session registry.
 * Airport, Netflix, Disney+, HBO and other providers all report through this single hub
 * so the home screen stays in place and shows real-time progress in the bottom black panel.
 */
object AutomationRuntime {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.CHINA)

    @Volatile
    var activeSession: AutomationSession? = null
        private set

    private var eventSink: ((String) -> Unit)? = null
    private var sessionChangedListener: ((AutomationSession?) -> Unit)? = null

    fun bindEventSink(sink: ((String) -> Unit)?) {
        eventSink = sink
    }

    fun bindSessionListener(listener: ((AutomationSession?) -> Unit)?) {
        sessionChangedListener = listener
    }

    fun attachSession(session: AutomationSession) {
        mainHandler.post {
            activeSession = session
            sessionChangedListener?.invoke(session)
        }
    }

    fun detachSession(webView: WebView?) {
        mainHandler.post {
            val current = activeSession ?: return@post
            if (webView == null || current.webView === webView) {
                activeSession = null
                sessionChangedListener?.invoke(null)
            }
        }
    }

    fun unlockActiveShield(): AutomationSession? {
        val session = activeSession ?: return null
        session.shieldActive = false
        mainHandler.post {
            session.listener?.onManualUnlock(session)
            emit(
                account = session.accountName,
                step = "已关闭保护蒙版，可手动操作浏览器",
                state = "info",
                channel = session.channel
            )
        }
        return session
    }

    fun emit(
        account: String,
        step: String,
        state: String = "running",
        channel: String = "airport"
    ) {
        val safeAccount = account.ifBlank { "GL" }
        val now = synchronized(timeFormat) { timeFormat.format(Date()) }
        val payload = JSONObject()
            .put("channel", channel)
            .put("account", safeAccount)
            .put("time", now)
            .put("step", step)
            .put("text", "【$safeAccount】$now $step")
            .put("state", state)
            .put("ts", System.currentTimeMillis())
            .toString()
        mainHandler.post {
            eventSink?.invoke(payload)
        }
    }
}
