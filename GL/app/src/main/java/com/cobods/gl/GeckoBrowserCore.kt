package com.cobods.gl

import android.content.Context
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.StorageController

/** Process-wide Gecko engine owner. Each browser tab owns its own GeckoSession. */
object GeckoBrowserCore {
    @Volatile private var runtime: GeckoRuntime? = null
    @Volatile private var legacySession: GeckoSession? = null

    @Synchronized
    fun runtime(context: Context): GeckoRuntime {
        return runtime ?: GeckoRuntime.create(context.applicationContext).also {
            runtime = it
        }
    }

    /** Creates and opens a new session with explicit multi-tab settings. */
    fun createSession(context: Context, settings: GeckoSessionSettings): GeckoSession {
        val session = GeckoSession(settings)
        session.open(runtime(context))
        return session
    }

    @Synchronized
    fun acquireSession(context: Context): GeckoSession {
        val engine = runtime(context)
        val existing = legacySession
        if (existing != null && existing.isOpen) return existing
        return GeckoSession().also {
            it.open(engine)
            legacySession = it
        }
    }

    @Synchronized
    fun currentSession(): GeckoSession? = legacySession

    @Synchronized
    fun destroySession() {
        try { legacySession?.close() } catch (_: Exception) { }
        legacySession = null
    }

    fun closeSession(session: GeckoSession?) {
        if (session == null) return
        try { session.close() } catch (_: Exception) { }
        if (legacySession === session) legacySession = null
    }

    /** Close the legacy session before clearing persistent browser data, as GeckoView requires. */
    fun resetAllData(context: Context, onComplete: (Boolean) -> Unit) {
        destroySession()
        runtime(context).storageController.clearData(StorageController.ClearFlags.ALL)
            .accept(
                { onComplete(true) },
                { onComplete(false) }
            )
    }
}
