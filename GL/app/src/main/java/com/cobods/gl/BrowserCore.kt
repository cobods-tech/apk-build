package com.cobods.gl

import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView

/**
 * Shared browser runtime used by the in-app browser and future feature clients.
 * Feature modules should own their task logic; this class owns URL policy and
 * WebView/session lifecycle only.
 */
object BrowserCore {
    fun normalizeHttpUrl(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        if (!value.contains("://")) value = "https://$value"
        val uri = android.net.Uri.parse(value)
        if (uri.scheme != "https" && uri.scheme != "http") return null
        if (uri.host.isNullOrBlank()) return null
        return value
    }

    fun createWebView(context: Context, configure: (WebView) -> Unit): WebView {
        return WebView(context).also(configure)
    }

    fun clearSession() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }

    fun destroy(webView: WebView) {
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.clearCache(true)
            webView.clearFormData()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        } catch (_: Exception) {
            // Best-effort teardown: one broken tab must not prevent other tabs closing.
        }
    }
}
