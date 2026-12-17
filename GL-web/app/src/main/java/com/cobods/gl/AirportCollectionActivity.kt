package com.cobods.gl

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Legacy Notes-style sequential real-page collector with strict per-account session teardown. */
class AirportCollectionCoordinator(private val activity: Activity, private val container: FrameLayout, private val itemsJson: String, private val taskId: String, private val onFinished: () -> Unit) {
    private data class Account(val id: String, val name: String, val url: String, val email: String, var password: String)
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { activity.getSharedPreferences("gl_data", Activity.MODE_PRIVATE) }
    private val accounts = mutableListOf<Account>()
    private var active = true
    private var currentStatus = ""
    private var index = 0
    private var page: WebView? = null
    private var injected = false
    private var accountDone = false
    private var taskFinished = false
    private var initialCleanupDone = false
    private val initialCleanupTimeout = Runnable {
        if (active && !initialCleanupDone) {
            initialCleanupDone = true
            taskFinished = true
            accounts.forEach { updateState(it.id, "failed", 0, "浏览器初始会话清理超时，批量任务已停止") }
            stopAndRelease()
        }
    }
    private var remaining: JSONObject? = null
    private var quotaText = ""
    private var traffic: JSONObject? = null
    private var orders: JSONArray? = null
    private val accountTimeout = Runnable { finishAccount(false, "网页等待超时") }

    fun start(): AirportCollectionCoordinator {
        val rows = try { JSONArray(itemsJson) } catch (_: Exception) { JSONArray() }
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            accounts += Account(row.optString("id"), row.optString("name", "机场账号"),
                row.optString("loginUrl").ifBlank { "https://rancho.mcwy.net/#/login" },
                row.optString("loginUser"), row.optString("loginPassword"))
        }
        if (taskId.isBlank() || accounts.isEmpty()) {
            active = false
            return this
        }
        // Clear any browser state left by an earlier app session before account #1.
        WebStorage.getInstance().deleteAllData()
        handler.postDelayed(initialCleanupTimeout, 8000L)
        CookieManager.getInstance().removeAllCookies {
            activity.runOnUiThread {
                if (active && !initialCleanupDone) {
                    initialCleanupDone = true
                    handler.removeCallbacks(initialCleanupTimeout)
                    CookieManager.getInstance().flush()
                    startNext()
                }
            }
        }
        return this
    }

    private fun startNext() {
        if (taskFinished || !active) return
        if (index >= accounts.size) {
            taskFinished = true
            setStatus("采集完成：" + accounts.size + " 个账号")
            handler.postDelayed({ stopAndRelease() }, 650)
            return
        }
        val account = accounts[index]
        injected = false; accountDone = false; remaining = null; quotaText = ""; traffic = null; orders = null
        val safeUrl = BrowserCore.normalizeHttpUrl(account.url)
        if (account.email.isBlank() || account.password.isBlank() || safeUrl == null || !safeUrl.startsWith("https://")) {
            updateState(account.id, "failed", 0, "机场登录网址或账号密码缺失/无效")
            index++
            handler.post { startNext() }
            return
        }
        updateState(account.id, "collecting", 12, "")
        setStatus("第 " + (index + 1) + "/" + accounts.size + " 个：" + account.name + " · 正在打开机场网页")
        val web = BrowserCore.createWebView(activity) { view ->
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.databaseEnabled = true
            view.settings.loadsImagesAutomatically = true
            view.settings.javaScriptCanOpenWindowsAutomatically = false
            view.webChromeClient = WebChromeClient()
        }
        page = web
        // Insert behind the visible GL page at full viewport size so responsive DOM scraping remains accurate.
        container.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        AutomationRuntime.attachSession(
            AutomationSession(
                channel = "airport",
                accountName = account.name,
                webView = web,
                unlockBehavior = ShieldUnlockBehavior.UNLOCK_ONLY,
                listener = object : AutomationShieldListener {
                    override fun onManualUnlock(session: AutomationSession) {
                        // Reserved per-channel hook: airport keeps default UNLOCK_ONLY behavior.
                    }
                }
            )
        )
        AutomationRuntime.emit(account.name, "正在打开浏览器", "running", "airport")
        web.addJavascriptInterface(ResultBridge(), "AirportResult")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                prefs.edit().putString("active_airport_browser_url", url).apply()
                if (!injected && !accountDone) injectAutomation(view, account)
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        handler.removeCallbacks(accountTimeout)
        handler.postDelayed(accountTimeout, 90_000L)
        web.loadUrl(safeUrl)
    }

    private fun injectAutomation(view: WebView, account: Account) {
        injected = true
        val automation = try { activity.assets.open("airport-login.js").bufferedReader().use { it.readText() } }
        catch (_: Exception) { finishAccount(false, "自动化脚本加载失败"); return }
        val bootstrap = "(function(){window.__airportCredentials={a:" +
            JSONObject.quote(account.email) + ",p:" + JSONObject.quote(account.password) +
            "};window.__airportBatch=true;window.__airportSingleSync=true;var s=document.createElement('script');s.text=" +
            JSONObject.quote(automation) + ";document.documentElement.appendChild(s);})();"
        updateState(account.id, "collecting", 30, "")
        view.evaluateJavascript(bootstrap, null)
    }

    inner class ResultBridge {
        @JavascriptInterface fun deliver(message: String) {
            activity.runOnUiThread {
                if (accountDone || taskFinished) return@runOnUiThread
                page?.url?.takeIf { it.startsWith("https://") }?.let {
                    prefs.edit().putString("active_airport_browser_url", it).apply()
                }
                when {
                    message.startsWith("__STATUS__") -> {
                        val state = try { JSONObject(message.removePrefix("__STATUS__")) } catch (_: Exception) { JSONObject() }
                        val value = state.optString("text", "网页处理中")
                        val account = accounts.getOrNull(index) ?: return@runOnUiThread
                        setStatus("第 " + (index + 1) + "/" + accounts.size + " 个：" + account.name + " · " + value)
                        updateState(account.id, "collecting", 55, if (state.optBoolean("error")) value else "")
                        if (value.startsWith("失败：") || value.startsWith("失败:")) handler.postDelayed({ finishAccount(false, value) }, 900L)
                        else if (value == "套餐同步结束" || value == "套餐信息已读取") handler.postDelayed({ finishAccount(true, "") }, 700L)
                    }
                    message.startsWith("__REMAINING__") -> remaining = try { JSONObject(message.removePrefix("__REMAINING__")) } catch (_: Exception) { null }
                    message.startsWith("__TRAFFIC__") -> traffic = try { JSONObject(message.removePrefix("__TRAFFIC__")) } catch (_: Exception) { null }
                    message.startsWith("__ORDERS__") -> orders = try { JSONObject(message.removePrefix("__ORDERS__")).optJSONArray("rows") } catch (_: Exception) { null }
                    message.startsWith("__QUOTA_SITE__") -> quotaText = message.removePrefix("__QUOTA_SITE__")
                    else -> if (message.startsWith("到期：") || (message.contains("剩余：") && message.contains("总量："))) quotaText = message
                }
            }
        }
    }

    private fun finishAccount(success: Boolean, message: String) {
        if (accountDone || taskFinished) return
        accountDone = true
        handler.removeCallbacks(accountTimeout)
        val account = accounts[index]
        if (success) {
            try {
                persistStats(account, System.currentTimeMillis())
                updateState(account.id, "collected", 90, "")
                setStatus(account.name + " · 数据已保存，正在清理网页会话")
            } catch (e: Exception) {
                updateState(account.id, "failed", 0, e.message ?: "保存采集数据失败")
                setStatus(account.name + " · 数据保存失败")
            }
        } else {
            updateState(account.id, "failed", 0, message.take(240))
            setStatus(account.name + " · 采集失败：" + message)
        }
        cleanupThenContinue()
    }

    private fun cleanupThenContinue() {
        val old = page
        page = null
        val accName = accounts.getOrNull(index)?.name ?: "GL"
        if (old != null) {
            AutomationRuntime.emit(accName, "正在销毁浏览器", "running", "airport")
            AutomationRuntime.detachSession(old)
        }
        old?.let { BrowserCore.destroy(it) }
        var callbackReceived = false
        val cleanupTimeout = Runnable {
            if (!callbackReceived && !taskFinished) {
                taskFinished = true
                updateState(accounts[index].id, "failed", 0, "浏览器会话清理未确认，已停止后续账号")
                setStatus("会话清理未确认，批量任务已安全停止")
                stopAndRelease()
            }
        }
        handler.postDelayed(cleanupTimeout, 3500L)
        try {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies { removed ->
                activity.runOnUiThread {
                    callbackReceived = true
                    handler.removeCallbacks(cleanupTimeout)
                    CookieManager.getInstance().flush()
                    // The callback itself confirms the deletion operation completed; false means
                    // there were no cookies to remove, not that the cleanup failed.
                    accounts[index].password = ""
                    index++
                    handler.postDelayed({ startNext() }, 180L)
                }
            }
        } catch (_: Exception) {
            taskFinished = true
            updateState(accounts[index].id, "failed", 0, "浏览器会话清理失败")
            setStatus("浏览器会话清理失败，批量任务已停止")
            stopAndRelease()
        }
    }

    private fun persistStats(account: Account, now: Long) {
        val all = JSONObject(prefs.getString("airport_stats", "{}") ?: "{}")
        val record = all.optJSONObject(account.id) ?: JSONObject()
        var totalGb = record.optDouble("totalGb", 0.0)
        var remainingGb = record.optDouble("remainingGb", 0.0)
        var usedGb = record.optDouble("lastUsedGb", 0.0)
        var freshQuota = false
        var expires = record.optString("expiresText", "—")
        remaining?.let {
            if (it.has("remaining")) remainingGb = it.optDouble("remaining") / 1_073_741_824.0
            if (it.has("today")) record.put("todayGb", it.optDouble("today") / 1_073_741_824.0)
        }
        val quota = Regex("到期：([^\\n]+).*?剩余：([0-9.]+) GB · 已用：([0-9.]+) GB / 总量：([0-9.]+) GB").find(quotaText)
        if (quota != null) {
            expires = quota.groupValues[1].trim()
            remainingGb = quota.groupValues[2].toDoubleOrNull() ?: remainingGb
            usedGb = quota.groupValues[3].toDoubleOrNull() ?: usedGb
            totalGb = quota.groupValues[4].toDoubleOrNull() ?: totalGb
            freshQuota = true
        }
        if (totalGb > 0.0) {
            if (freshQuota) remainingGb = (totalGb - usedGb).coerceAtLeast(0.0)
            else if (remaining != null && remaining!!.has("remaining")) usedGb = (totalGb - remainingGb).coerceAtLeast(0.0)
            else if (usedGb <= 0.0) usedGb = (totalGb - remainingGb).coerceAtLeast(0.0)
            else remainingGb = (totalGb - usedGb).coerceAtLeast(0.0)
        }
        traffic?.let { rows ->
            val daily = JSONArray()
            val dates = rows.keys()
            val today = dayKey(now)
            val yesterday = dayKey(now - 86_400_000L)
            var todayGb = 0.0
            var yesterdayGb = 0.0
            while (dates.hasNext()) {
                val date = dates.next()
                val bytes = rows.optDouble(date, 0.0).coerceAtLeast(0.0)
                daily.put(JSONObject().put("date", date).put("chargedBytes", bytes))
                if (date == today) todayGb = bytes / 1_073_741_824.0
                if (date == yesterday) yesterdayGb = bytes / 1_073_741_824.0
            }
            record.put("dailyTraffic", daily).put("todayGb", todayGb).put("yesterdayGb", yesterdayGb)
        }
        if (totalGb > 0.0) record.put("historyGb", (usedGb - record.optDouble("todayGb", 0.0) - record.optDouble("yesterdayGb", 0.0)).coerceAtLeast(0.0))
        orders?.let { rows ->
            val paid = JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val date = row.optString("date")
                val time = row.optString("time")
                paid.put(JSONObject().put("date", date).put("timestamp", parseOrderTime(date, time))
                    .put("amountYuan", row.optDouble("cents", 0.0) / 100.0).put("status", 3))
            }
            record.put("orders", paid).put("ordersError", "")
        }
        record.put("totalGb", totalGb).put("remainingGb", remainingGb).put("lastUsedGb", usedGb)
            .put("expiresText", expires).put("lastCheck", now).put("status", "正常").put("error", "")
        all.put(account.id, record)
        if (!prefs.edit().putString("airport_stats", all.toString()).commit()) throw IllegalStateException("机场统计数据写入失败")
    }

    private fun dayKey(time: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }.format(Date(time))

    private fun parseOrderTime(day: String, time: String): Long = try {
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }
        f.parse(day + " " + if (time.length == 5) time + ":00" else time)?.time?.div(1000L) ?: 0L
    } catch (_: Exception) { 0L }

    private fun updateState(id: String, stage: String, progress: Int, error: String) {
        if (id.isBlank()) return
        try {
            val all = JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
            val state = all.optJSONObject(id) ?: JSONObject()
            state.put("taskId", taskId).put("stage", stage).put("progress", progress)
                .put("updatedAt", System.currentTimeMillis()).put("error", error.take(300))
            all.put(id, state)
            prefs.edit().putString("airport_collection_state", all.toString()).apply()
        } catch (_: Exception) { }
    }

    private fun setStatus(value: String) {
        currentStatus = value
        val acc = accounts.getOrNull(index)
        acc?.let { updateStatusText(it.id, value) }
        val step = value.substringAfter(" · ", value).trim()
        val state = when {
            step.startsWith("失败") || step.contains("失败") || step.contains("超时") -> "failed"
            step.contains("完成") || step.contains("已保存") || step.contains("同步结束") -> "done"
            else -> "running"
        }
        AutomationRuntime.emit(acc?.name ?: "GL", step, state, "airport")
    }

    private fun updateStatusText(id: String, value: String) {
        try {
            val all = JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
            val state = all.optJSONObject(id) ?: return
            if (state.optString("taskId") != taskId) return
            state.put("statusText", value).put("updatedAt", System.currentTimeMillis())
            all.put(id, state)
            prefs.edit().putString("airport_collection_state", all.toString()).apply()
        } catch (_: Exception) { }
    }

    fun cancel() {
        if (!active || taskFinished) return
        taskFinished = true
        handler.removeCallbacks(accountTimeout)
        accounts.getOrNull(index)?.let { updateState(it.id, "failed", 0, "主界面关闭，采集任务已停止") }
        stopAndRelease()
    }

    private fun stopAndRelease() {
        if (!active) return
        page?.let {
            AutomationRuntime.emit(accounts.getOrNull(index)?.name ?: "GL", "正在销毁浏览器", "running", "airport")
            AutomationRuntime.detachSession(it)
        }
        active = false
        handler.removeCallbacks(accountTimeout)
        handler.removeCallbacks(initialCleanupTimeout)
        page?.let { BrowserCore.destroy(it) }
        page = null
        try { WebStorage.getInstance().deleteAllData() } catch (_: Exception) { }
        try { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() } catch (_: Exception) { }
        page = null
        accounts.forEach { it.password = "" }
        prefs.edit().remove("active_airport_browser_url").apply()
        onFinished()
    }
}
