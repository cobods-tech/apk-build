package com.cobods.gl

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Separate WebView session for the legacy Notes-style real-page subscription flow. */
class AirportCopyActivity : Activity() {
    private lateinit var page: WebView
    private lateinit var status: TextView
    private var accountId = ""
    private var email = ""
    private var password = ""
    private var loginUrl = ""
    private var subscribeUrl = ""
    private var verified = false
    private var finished = false
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { finishResult(false, "网页操作超时，未确认订阅凭证", "timeout") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accountId = intent.getStringExtra("account_id").orEmpty()
        email = intent.getStringExtra("account_email").orEmpty()
        password = intent.getStringExtra("account_password").orEmpty()
        loginUrl = intent.getStringExtra("url").orEmpty()
        if (accountId.isBlank() || email.isBlank() || password.isBlank() ||
            !loginUrl.startsWith("https://")) {
            finishResult(false, "机场账号资料或 HTTPS 登录地址无效", "invalid_setup")
            return
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        status = TextView(this).apply {
            text = "订阅2：正在打开机场网页…"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(31, 75, 105))
            setPadding(12, 10, 12, 10)
        }
        page = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.textZoom = 80
            webChromeClient = WebChromeClient()
            addJavascriptInterface(AirportResultBridge(), "AirportResult")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    injectAutomation(view)
                }
            }
        }
        root.addView(status, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        CookieManager.getInstance().setAcceptCookie(true)
        handler.postDelayed(timeout, 330_000L)
        page.loadUrl(loginUrl)
    }

    private fun injectAutomation(view: WebView) {
        if (finished) return
        val automation = try { assets.open("airport-login.js").bufferedReader().use { it.readText() } }
            catch (_: Exception) { finishResult(false, "订阅自动化脚本加载失败", "script_error"); return }
        val bootstrap = "(function(){window.__airportCredentials={a:" +
            JSONObject.quote(email) + ",p:" + JSONObject.quote(password) +
            "};window.__airportCopy=true;var s=document.createElement('script');s.text=" +
            JSONObject.quote(automation) + ";document.documentElement.appendChild(s);})();"
        view.evaluateJavascript(bootstrap, null)
    }

    private fun persistScrapeDiagnostic(raw: String) {
        if (!BuildConfig.DEBUG) return
        try {
            var safe = raw
            val secretPattern = Regex("""(?i)(["']?(?:password|passwd|email|username|loginUser|loginPassword|auth_data|authorization|token|access_token|refresh_token|subscribe_url|cookie|set-cookie)["']?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^,\s}&]+)""")
            safe = secretPattern.replace(safe) { it.groupValues[1] + "\"[已隐藏]\"" }
            safe = safe.replace(Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]+"""), "Bearer [已隐藏]")
            safe = safe.replace(Regex("""https?://[^\s"'<>]+"""), "[链接已隐藏]").take(1200)
            val prefs = getSharedPreferences("gl_data", Context.MODE_PRIVATE)
            val rows = org.json.JSONArray(prefs.getString("message_logs", "[]") ?: "[]")
            rows.put(JSONObject().put("type", "scrape").put("title", "订阅网页诊断")
                .put("detail", safe).put("time", System.currentTimeMillis()))
            while (rows.length() > 500) rows.remove(0)
            prefs.edit().putString("message_logs", rows.toString()).apply()
        } catch (_: Exception) { }
    }

    inner class AirportResultBridge {
        @JavascriptInterface fun deliver(message: String) {
            runOnUiThread {
                if (finished) return@runOnUiThread
                when {
                    message.startsWith("__STATUS__") -> {
                        try {
                            val state = JSONObject(message.removePrefix("__STATUS__"))
                            val text = state.optString("text", "网页处理中")
                            status.text = "订阅2：" + text
                            if (state.optBoolean("error", false)) {
                                handler.postDelayed({ finishResult(false, text, "web_error") }, 900L)
                            }
                            if (text == "订阅凭证检查完成") verified = true
                        } catch (_: Exception) { status.text = "订阅2：网页处理中…" }
                    }
                    message == "__CAPTCHA__" -> {
                        status.text = "订阅2：需要人工验证，请在网页中完成验证"
                        Toast.makeText(this@AirportCopyActivity, "请在机场网页中完成验证码，程序不会绕过验证", Toast.LENGTH_LONG).show()
                    }
                    message.startsWith("__DIAG__") -> {
                        persistScrapeDiagnostic(message.removePrefix("__DIAG__"))
                    }
                }
            }
        }

        @JavascriptInterface fun copySubscription(url: String): Boolean {
            val value = url.trim()
            if (!value.startsWith("https://") || value.any { it.isWhitespace() }) return false
            return try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("机场订阅", value))
                subscribeUrl = value
                true
            } catch (_: Exception) { false }
        }

        @JavascriptInterface fun readClipboard(): String {
            return try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.primaryClip?.getItemAt(0)?.coerceToText(this@AirportCopyActivity)?.toString().orEmpty()
            } catch (_: Exception) { "" }
        }

        @JavascriptInterface fun touch(x: Double, y: Double): Boolean {
            val latch = CountDownLatch(1)
            var delivered = false
            return try {
                runOnUiThread {
                    try {
                        val density = resources.displayMetrics.density
                        val px = (x * density).toFloat()
                        val py = (y * density).toFloat()
                        val down = SystemClock.uptimeMillis()
                        val downEvent = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, px, py, 0)
                        val upEvent = MotionEvent.obtain(down, down + 55, MotionEvent.ACTION_UP, px, py, 0)
                        try {
                            page.dispatchTouchEvent(downEvent)
                            page.dispatchTouchEvent(upEvent)
                            delivered = true
                        } finally {
                            downEvent.recycle()
                            upEvent.recycle()
                        }
                    } finally { latch.countDown() }
                }
                latch.await(1500, TimeUnit.MILLISECONDS) && delivered
            } catch (_: Exception) { false }
        }

        @JavascriptInterface fun cleanAirport() {
            runOnUiThread {
                val success = verified && subscribeUrl.isNotBlank()
                finishResult(success,
                    if (success) "已确认订阅凭证并复制链接" else "网页未确认订阅凭证",
                    if (success) "success" else "verification_failed")
            }
        }
    }

    private fun persistSubscription2Result(success: Boolean, message: String, reason: String) {
        try {
            val prefs = getSharedPreferences("gl_data", Context.MODE_PRIVATE)
            val rows = org.json.JSONArray(prefs.getString("message_logs", "[]") ?: "[]")
            rows.put(JSONObject().put("type", "scrape")
                .put("title", "订阅2流程结束")
                .put("detail", message.take(240))
                .put("result", if (success) "success" else "failed")
                .put("reason", reason)
                .put("time", System.currentTimeMillis()))
            while (rows.length() > 500) rows.remove(0)
            prefs.edit().putString("message_logs", rows.toString()).apply()
        } catch (_: Exception) { }
    }

    private fun finishResult(success: Boolean, message: String, reason: String = if (success) "success" else "failed") {
        if (finished) return
        finished = true
        handler.removeCallbacks(timeout)
        persistSubscription2Result(success, message, reason)
        val result = intent
        result.putExtra("account_id", accountId)
        result.putExtra("subscribe_url", if (success) subscribeUrl else "")
        result.putExtra("message", message.take(180))
        result.putExtra("result_reason", reason)
        setResult(if (success) RESULT_OK else RESULT_CANCELED, result)
        try {
            page.stopLoading()
            page.loadUrl("about:blank")
            page.clearHistory()
            page.clearCache(true)
            page.clearFormData()
            (page.parent as? ViewGroup)?.removeView(page)
            page.destroy()
        } catch (_: Exception) { }
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        password = ""
        email = ""
        finish()
    }

    override fun onBackPressed() {
        finishResult(false, "用户主动返回并关闭了订阅2网页操作", "user_back")
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        if (!finished) persistSubscription2Result(false, "订阅2页面被系统关闭，流程未完成", "activity_destroyed")
        password = ""
        email = ""
        super.onDestroy()
    }
}
