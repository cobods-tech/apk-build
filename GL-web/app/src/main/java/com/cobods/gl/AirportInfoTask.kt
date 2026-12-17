package com.cobods.gl

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONObject

/**
 * Note 协议的单账号「一键更新 / 抓取」执行器。
 * 打开机场网页 → 注入 airport-login.js → 把 __STATUS__ / __REMAINING__ /
 * __TRAFFIC__ / __ORDERS__ / __QUOTA_SITE__ / 套餐文本 原样回传主界面 JS，
 * 结束后清理会话并回报 __BATCH_CLEAN_OK__ / __BATCH_CLEAN_FAIL__。
 */
class AirportInfoTask(
    private val activity: Activity,
    private val container: FrameLayout,
    private val hostWeb: WebView,
    val taskId: String,
    private val url: String,
    private val email: String,
    private val password: String,
    private val onFinished: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var page: WebView? = null
    private var injected = false
    private var ended = false
    private var cleaning = false
    private val timeout = Runnable { fail("失败：等待超时") }

    fun start() {
        val safeUrl = BrowserCore.normalizeHttpUrl(url)
        if (email.isBlank() || password.isBlank() || safeUrl == null || !safeUrl.startsWith("https://")) {
            fail("失败：机场登录网址或账号密码缺失/无效")
            return
        }
        status("正在打开机场网页", false)
        val web = BrowserCore.createWebView(activity) { view ->
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.databaseEnabled = true
            view.settings.loadsImagesAutomatically = true
            view.settings.javaScriptCanOpenWindowsAutomatically = false
            view.webChromeClient = WebChromeClient()
        }
        page = web
        container.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        AutomationRuntime.attachSession(
            AutomationSession(
                channel = "airport",
                accountName = email,
                webView = web,
                unlockBehavior = ShieldUnlockBehavior.UNLOCK_ONLY,
                listener = object : AutomationShieldListener {}
            )
        )
        AutomationRuntime.emit(email, "正在打开浏览器", "running", "airport")
        web.addJavascriptInterface(Bridge(), "AirportResult")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, loadedUrl: String) {
                if (!injected && !ended) inject(view)
            }
        }
        handler.postDelayed(timeout, 90000L)
        CookieManager.getInstance().setAcceptCookie(true)
        web.loadUrl(safeUrl)
    }

    private fun inject(view: WebView) {
        injected = true
        val automation = try {
            activity.assets.open("airport-login.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            fail("失败：自动化脚本加载失败"); return
        }
        val bootstrap = "(function(){window.__airportCredentials={a:" + JSONObject.quote(email) +
            ",p:" + JSONObject.quote(password) +
            "};window.__airportBatch=true;window.__airportSingleSync=true;var s=document.createElement('script');s.text=" +
            JSONObject.quote(automation) + ";document.documentElement.appendChild(s);})();"
        status("正在登录并读取套餐信息", false)
        view.evaluateJavascript(bootstrap, null)
    }

    inner class Bridge {
        @JavascriptInterface fun deliver(message: String) {
            activity.runOnUiThread { handle(message) }
        }
    }

    private fun handle(message: String) {
        if (ended || message.isEmpty()) return
        when {
            message.startsWith("__STATUS__") -> {
                val payload = message.removePrefix("__STATUS__")
                emit("__STATUS__" + payload)
                val state = try { JSONObject(payload) } catch (_: Exception) { JSONObject() }
                val text = state.optString("text", "")
                if (state.optBoolean("error") || text.startsWith("失败：") || text.startsWith("失败:")) {
                    fail(text.ifBlank { "失败：更新失败" })
                } else if (text == "套餐同步结束" || text == "套餐信息已读取" || text == "剩余流量已读取" ||
                    text == "已保存网站显示" || text == "已完成订单同步") {
                    finish(true)
                }
            }
            message.startsWith("__REMAINING__") || message.startsWith("__TRAFFIC__") ||
                message.startsWith("__ORDERS__") || message.startsWith("__QUOTA_SITE__") -> emit(message)
            message.startsWith("__CAPTCHA__") -> {
                emit("__CAPTCHA__")
                fail("失败：机场要求人工验证")
            }
            message.startsWith("到期：") || message.contains("剩余：") || message == "套餐同步结束" || message == "套餐信息已读取" -> {
                emit(message)
                if (message == "套餐同步结束" || message == "套餐信息已读取") finish(true)
            }
            else -> {
                if (message.length <= 400) emit(message)
            }
        }
    }

    private fun status(text: String, error: Boolean) {
        emit("__STATUS__" + JSONObject().put("text", text).put("error", error).toString())
    }

    private fun fail(message: String) {
        if (ended) return
        status(message, true)
        finish(false)
    }

    private fun emit(payload: String) {
        if (hostWeb == null) return
        val js = "window.airportResult && window.airportResult(" + JSONObject.quote(taskId + "|" + payload) + ");"
        activity.runOnUiThread { try { hostWeb.evaluateJavascript(js, null) } catch (_: Exception) { } }
    }

    fun finish(ok: Boolean) {
        if (cleaning) return
        cleaning = true
        ended = true
        handler.removeCallbacks(timeout)
        val old = page
        page = null
        if (old != null) {
            AutomationRuntime.detachSession(old)
            BrowserCore.destroy(old)
        }
        var reported = false
        fun report(success: Boolean) {
            if (reported) return
            reported = true
            emit(if (success) "__BATCH_CLEAN_OK__" else "__BATCH_CLEAN_FAIL__")
            try { onFinished() } catch (_: Exception) { }
        }
        handler.postDelayed({ report(false) }, 3500L)
        try {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies {
                activity.runOnUiThread {
                    try { CookieManager.getInstance().flush() } catch (_: Exception) { }
                    report(ok)
                }
            }
        } catch (_: Exception) {
            report(false)
        }
    }

    fun cancel() {
        if (!cleaning) finish(false)
    }
}
