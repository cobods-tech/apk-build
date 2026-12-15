package com.cobods.gl

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.ValueCallback
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.zxing.integration.android.IntentIntegrator
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.UUID

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var backupFileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingBackupJson: String? = null
    private val prefs by lazy { getSharedPreferences("gl_data", Context.MODE_PRIVATE) }
    private val accountKeyAlias = "gl_streaming_accounts_key"
    private val activationInProgress = mutableSetOf<String>()
    private val collectionStateLock = Any()

    private fun accountSecretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(accountKeyAlias, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(accountKeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun encryptAccounts(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, accountSecretKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decryptAccounts(): String {
        val packed = prefs.getString("streaming_accounts_enc", null) ?: return "[]"
        return try {
            val bytes = Base64.decode(packed, Base64.NO_WRAP)
            val iv = bytes.copyOfRange(0, 12)
            val payload = bytes.copyOfRange(12, bytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, accountSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(payload), Charsets.UTF_8)
        } catch (_: Exception) { "[]" }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: WebChromeClient.FileChooserParams?
            ): Boolean {
                backupFileChooserCallback?.onReceiveValue(null)
                backupFileChooserCallback = filePathCallback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
                }
                return try {
                    startActivityForResult(intent, 8302)
                    true
                } catch (_: Exception) {
                    backupFileChooserCallback?.onReceiveValue(null)
                    backupFileChooserCallback = null
                    false
                }
            }
        }
        web.webViewClient = WebViewClient()
        web.addJavascriptInterface(Bridge(), "GLNative")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
        if (prefs.getBoolean("airport_monitor_enabled", true)) scheduleMonitor()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 301)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("gl_airport", "机场流量提醒", NotificationManager.IMPORTANCE_HIGH)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun enqueueAirportCollection(accountId: String? = null): String {
        if (!prefs.getBoolean("airport_monitor_enabled", true)) return ""
        val taskId = UUID.randomUUID().toString()
        val data = Data.Builder().putString("taskId", taskId).apply {
            if (!accountId.isNullOrBlank()) putString("accountId", accountId)
        }.build()
        val request = OneTimeWorkRequestBuilder<AirportMonitorWorker>()
            .setInputData(data)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("gl_airport_manual")
            .build()
        val wm = WorkManager.getInstance(this)
        // User commands supersede older user commands and temporarily yield the hourly job.
        synchronized(collectionStateLock) {
            val all = try { JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            // A new manual command replaces the previous unique worker. Mark every unfinished
            // row from the old generation terminal first, including accounts not in this command.
            val oldKeys = all.keys()
            while (oldKeys.hasNext()) {
                val oldId = oldKeys.next()
                val oldState = all.optJSONObject(oldId) ?: continue
                if (oldState.optString("taskId") != taskId &&
                    oldState.optString("stage") in setOf("queued", "collecting", "collected", "refreshed")) {
                    oldState.put("stage", "failed").put("progress", 0)
                        .put("error", "已被新的采集任务替代")
                        .put("updatedAt", System.currentTimeMillis())
                }
            }
            val targets = JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]")
            var targetFound = false
            for (i in 0 until targets.length()) {
                val account = targets.optJSONObject(i) ?: continue
                val id = account.optString("id", i.toString())
                if (accountId.isNullOrBlank() && !account.optBoolean("enabled", true)) continue
                if (!accountId.isNullOrBlank() && id != accountId) continue
                targetFound = true
                all.put(id, JSONObject().put("taskId", taskId).put("stage", "queued")
                    .put("progress", 3).put("updatedAt", System.currentTimeMillis()).put("error", ""))
            }
            if (!targetFound) return ""
            if (!prefs.edit().putString("active_manual_collection_task", taskId)
                    .putString("airport_collection_state", all.toString()).commit()) return ""
        }
        wm.cancelUniqueWork("gl_airport_hourly")
        wm.enqueueUniqueWork("gl_airport_manual", ExistingWorkPolicy.REPLACE, request)
        return taskId
    }

    private fun scheduleMonitor() {
        if (!prefs.getString("active_manual_collection_task", "").isNullOrBlank()) return
        val request = PeriodicWorkRequestBuilder<AirportMonitorWorker>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("gl_airport_hourly", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    private fun sanitizeDiagnosticPreview(raw: String): String {
        if (!BuildConfig.DEBUG) return ""
        val secretPattern = Regex("""(?i)(["']?(?:auth_data|password|passwd|email|username|loginUser|loginPassword|authorization|token|access_token|refresh_token|subscribe_url|cookie|set-cookie)["']?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^,\s}&]+)""")
        val safe = secretPattern.replace(raw) { it.groupValues[1] + "\"[已隐藏]\"" }
        val noBearer = safe.replace(Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]+"""), "Bearer [已隐藏]")
        return noBearer.replace(Regex("""https?://[^\s"'<>]+"""), "[链接已隐藏]").take(800)
    }

    private fun persistSubscribeDiagnostic(
        accountId: String,
        client: V2BoardClient?,
        outcome: String,
        errorMessage: String = ""
    ) {
        if (!BuildConfig.DEBUG) return
        try {
            val diagnostic = client?.getLastDiagnostic() ?: JSONObject()
            val httpStatus = diagnostic.optString("httpStatus", "")
            val endpoint = diagnostic.optString("endpoint", "").substringBefore("?").take(160)
            val responsePreview = sanitizeDiagnosticPreview(diagnostic.optString("responsePreview", ""))
            val now = System.currentTimeMillis()
            val row = JSONObject()
                .put("time", now)
                .put("result", diagnostic.optString("result", outcome))
                .put("httpStatus", httpStatus)
                .put("endpoint", endpoint)
                .put("method", diagnostic.optString("method"))
                .put("elapsedMs", diagnostic.optLong("elapsedMs", -1L))
                .put("phase", diagnostic.optString("phase"))
                .put("failureStage", diagnostic.optString("failureStage"))
                .put("exceptionClass", diagnostic.optString("exceptionClass"))
                .put("responsePreview", responsePreview)
            if (errorMessage.isNotBlank()) row.put("message", errorMessage.take(180))
            val logsKey = "subscribe_logs_" + accountId
            val logs = try { JSONArray(prefs.getString(logsKey, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            logs.put(row)
            while (logs.length() > 100) logs.remove(0)
            prefs.edit().putString(logsKey, logs.toString()).apply()
            val detail = buildString {
                append("结果：").append(diagnostic.optString("result", outcome))
                if (endpoint.isNotBlank()) append("；接口：").append(diagnostic.optString("method")).append(" ").append(endpoint)
                val elapsed = diagnostic.optLong("elapsedMs", -1L)
                if (elapsed >= 0L) append("；耗时：").append(elapsed).append("ms")
                val stage = diagnostic.optString("failureStage").ifBlank { diagnostic.optString("phase") }
                if (stage.isNotBlank()) append("；阶段：").append(stage)
                if (errorMessage.isNotBlank()) append("；错误：").append(errorMessage.take(180))
            }
            appendMessageLog("scrape", "机场订阅接口诊断", detail, httpStatus, responsePreview)
        } catch (_: Exception) { }
    }

    @Synchronized
    private fun appendMessageLog(type: String, title: String, detail: String, httpStatus: String = "", preview: String = "") {
        try {
            val key = "message_logs"
            val rows = org.json.JSONArray(prefs.getString(key, "[]") ?: "[]")
            rows.put(JSONObject().put("type", type).put("title", title).put("detail", detail.take(1200))
                .put("time", System.currentTimeMillis()).put("httpStatus", httpStatus)
                .put("preview", preview.take(2400)))
            while (rows.length() > 500) rows.remove(0)
            prefs.edit().putString(key, rows.toString()).apply()
        } catch (_: Exception) { }
    }

    inner class Bridge {
        @JavascriptInterface fun openBrowserHome() { runOnUiThread { startActivity(Intent(this@MainActivity, BrowserActivity::class.java)) } }
        @JavascriptInterface fun saveAirports(json: String) {
            try {
                val incoming = JSONArray(json); val publicRows = JSONArray(); val secrets = JSONObject()
                for (i in 0 until incoming.length()) {
                    val item = incoming.optJSONObject(i) ?: continue
                    val copy = JSONObject(item.toString()); val id = copy.optString("id", i.toString())
                    copy.put("baseUrl", V2BoardClient.normalizeApiBase(copy.optString("baseUrl")))
                    val login = JSONObject().put("loginUrl", copy.optString("loginUrl")).put("loginUser", copy.optString("loginUser")).put("loginPassword", copy.optString("loginPassword"))
                    if (login.optString("loginUser").isNotBlank() || login.optString("loginPassword").isNotBlank()) secrets.put(id, login)
                    copy.remove("loginUser"); copy.remove("loginPassword"); publicRows.put(copy)
                }
                prefs.edit().putString("airport_accounts", publicRows.toString()).putString("airport_credentials_enc", encryptAccounts(secrets.toString())).apply()
            } catch (_: Exception) { }
            if (prefs.getBoolean("airport_monitor_enabled", true)) scheduleMonitor()
        }
        @JavascriptInterface fun loadAirports(): String {
            val rows = JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]")
            val secrets = try { JSONObject(decryptAirportCredentials()) } catch (_: Exception) { JSONObject() }
            for (i in 0 until rows.length()) { val item = rows.optJSONObject(i) ?: continue; val secret = secrets.optJSONObject(item.optString("id")) ?: continue; item.put("loginUrl", secret.optString("loginUrl")); item.put("loginUser", secret.optString("loginUser")); item.put("loginPassword", secret.optString("loginPassword")) }
            return rows.toString()
        }
        private fun decryptAirportCredentials(): String {
            val packed = prefs.getString("airport_credentials_enc", null) ?: return "{}"
            return try { val bytes = Base64.decode(packed, Base64.NO_WRAP); val iv = bytes.copyOfRange(0, 12); val payload = bytes.copyOfRange(12, bytes.size); val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, accountSecretKey(), GCMParameterSpec(128, iv)); String(cipher.doFinal(payload), Charsets.UTF_8) } catch (_: Exception) { "{}" }
        }
        @JavascriptInterface fun loadAirportStats(): String = prefs.getString("airport_stats", "{}") ?: "{}"
        @JavascriptInterface fun logEvent(type: String, title: String, detail: String) {
            val safeType = if (type in setOf("operation", "system", "scrape")) type else "operation"
            appendMessageLog(safeType, title, detail)
        }
        @JavascriptInterface fun loadMessageLogs(): String = prefs.getString("message_logs", "[]") ?: "[]"
        @JavascriptInterface fun saveAirportStats(json: String) {
            try { prefs.edit().putString("airport_stats", JSONObject(json).toString()).apply() } catch (_: Exception) { }
        }
        @JavascriptInterface fun saveMessageLogs(json: String) {
            try { prefs.edit().putString("message_logs", JSONArray(json).toString()).apply() } catch (_: Exception) { }
        }
        @JavascriptInterface fun saveBackupFile(json: String): Boolean {
            if (json.isBlank() || json.length > 15 * 1024 * 1024) return false
            runOnUiThread {
                pendingBackupJson = json
                val fileName = "GL-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".json"
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, fileName)
                }
                try {
                    startActivityForResult(intent, 8301)
                } catch (_: Exception) {
                    pendingBackupJson = null
                    android.widget.Toast.makeText(this@MainActivity, "无法打开系统文件保存窗口", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            return true
        }

        @JavascriptInterface fun exportBackupData(): String {
            return try {
                val ids = JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]")
                val states = JSONObject()
                val logs = JSONObject()
                for (i in 0 until ids.length()) {
                    val id = ids.optJSONObject(i)?.optString("id") ?: continue
                    states.put(id, JSONObject(prefs.getString("subscribe_state_" + id, "{}") ?: "{}"))
                    logs.put(id, JSONArray(prefs.getString("subscribe_logs_" + id, "[]") ?: "[]"))
                    val state2 = prefs.getString("subscribe2_state_" + id, null)
                    if (state2 != null) states.put(id + "__subscribe2", JSONObject(state2))
                }
                JSONObject()
                    .put("airportStats", JSONObject(prefs.getString("airport_stats", "{}") ?: "{}"))
                    .put("messageLogs", JSONArray(prefs.getString("message_logs", "[]") ?: "[]"))
                    .put("subscribeStates", states)
                    .put("subscribeLogs", logs)
                    .put("subscribeTemplate", prefs.getString("subscribe_template", "") ?: "")
                    .put("monitorEnabled", prefs.getBoolean("airport_monitor_enabled", true))
                    .toString()
            } catch (_: Exception) { "{}" }
        }
        @JavascriptInterface fun importBackupData(json: String): Boolean {
            return try {
                val data = JSONObject(json)
                val editor = prefs.edit()
                if (data.has("airportStats")) editor.putString("airport_stats", data.optJSONObject("airportStats")?.toString() ?: "{}")
                if (data.has("messageLogs")) editor.putString("message_logs", data.optJSONArray("messageLogs")?.toString() ?: "[]")
                if (data.has("subscribeTemplate")) editor.putString("subscribe_template", data.optString("subscribeTemplate"))
                if (data.has("monitorEnabled")) editor.putBoolean("airport_monitor_enabled", data.optBoolean("monitorEnabled", true))
                val states = data.optJSONObject("subscribeStates") ?: JSONObject()
                val logs = data.optJSONObject("subscribeLogs") ?: JSONObject()
                val keys = states.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    if (id.endsWith("__subscribe2")) editor.putString("subscribe2_state_" + id.removeSuffix("__subscribe2"), states.optJSONObject(id)?.toString() ?: "{}")
                    else editor.putString("subscribe_state_" + id, states.optJSONObject(id)?.toString() ?: "{}")
                }
                val logKeys = logs.keys()
                while (logKeys.hasNext()) {
                    val id = logKeys.next()
                    editor.putString("subscribe_logs_" + id, logs.optJSONArray(id)?.toString() ?: "[]")
                }
                if (!editor.commit()) return false
                if (prefs.getBoolean("airport_monitor_enabled", true)) scheduleMonitor()
                else WorkManager.getInstance(this@MainActivity).cancelUniqueWork("gl_airport_hourly")
                true
            } catch (_: Exception) { false }
        }

        @JavascriptInterface fun saveStreamingAccounts(json: String) {
            try { prefs.edit().putString("streaming_accounts_enc", encryptAccounts(json)).apply() }
            catch (_: Exception) { runOnUiThread { showNotice("保存失败", "账号资料加密存储失败") } }
        }
        @JavascriptInterface fun loadStreamingAccounts(): String = decryptAccounts()
        @JavascriptInterface fun openAirportLogin(accountId: String) {
            runOnUiThread {
                try {
                    val accounts = JSONArray(loadAirports()); var found: org.json.JSONObject? = null
                    for (i in 0 until accounts.length()) { val item = accounts.optJSONObject(i); if (item?.optString("id") == accountId) { found = item; break } }
                    val item = found ?: return@runOnUiThread; val url = item.optString("loginUrl").trim(); val uri = android.net.Uri.parse(url)
                    appendMessageLog("operation", "点击机场登录", item.optString("name"))
                    if (uri.scheme != "https" || uri.host.isNullOrBlank()) { showNotice("无法打开机场登录页", "请先为该机场填写 HTTPS 登录网址"); return@runOnUiThread }
                    startActivity(Intent(this@MainActivity, BrowserActivity::class.java).putExtra("url", url).putExtra("account_email", item.optString("loginUser")).putExtra("account_password", item.optString("loginPassword")).putExtra("airport_login", true).putExtra("airport_id", accountId))
                } catch (_: Exception) { showNotice("无法打开机场登录页", "请检查登录网址和账号资料") }
            }
        }
        @JavascriptInterface fun openAccountLogin(url: String, accountId: String) {
            runOnUiThread {
                try {
                    val uri = android.net.Uri.parse(url)
                    if (uri.scheme != "https") return@runOnUiThread
                    val accounts = JSONArray(decryptAccounts())
                    var found: org.json.JSONObject? = null
                    for (i in 0 until accounts.length()) {
                        val item = accounts.optJSONObject(i)
                        if (item?.optString("id") == accountId) { found = item; break }
                    }
                    val item = found ?: return@runOnUiThread
                    appendMessageLog("operation", "点击流媒体登录", item.optString("service") + " · " + item.optString("username"))
                    startActivity(Intent(this@MainActivity, BrowserActivity::class.java)
                        .putExtra("url", url)
                        .putExtra("account_email", item.optString("username"))
                        .putExtra("account_password", item.optString("password")))
                } catch (_: Exception) { showNotice("无法打开登录页", "请检查账号资料和登录网址") }
            }
        }
        @JavascriptInterface fun openBrowser(url: String) {
            runOnUiThread {
                try {
                    val uri = android.net.Uri.parse(url)
                    if (uri.scheme == "https" || uri.scheme == "http") {
                        startActivity(Intent(this@MainActivity, BrowserActivity::class.java).putExtra("url", url))
                    }
                } catch (_: Exception) {}
            }
        }
        @JavascriptInterface fun isAirportMonitoringEnabled(): Boolean = prefs.getBoolean("airport_monitor_enabled", true)
        @JavascriptInterface fun setAirportMonitoring(enabled: Boolean) {
            prefs.edit().putBoolean("airport_monitor_enabled", enabled).apply()
            if (enabled) scheduleMonitor() else WorkManager.getInstance(this@MainActivity).cancelUniqueWork("gl_airport_hourly")
        }
        @JavascriptInterface fun runAirportCheck(): String = enqueueAirportCollection()

        @JavascriptInterface fun runAirportCheckForAccount(accountId: String): String =
            enqueueAirportCollection(accountId)

        @JavascriptInterface fun loadAirportCollectionStates(): String =
            prefs.getString("airport_collection_state", "{}") ?: "{}"

        @JavascriptInterface fun markAirportStatsRefreshed(accountId: String, taskId: String): Boolean {
            return try {
                val all = JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
                val state = all.optJSONObject(accountId) ?: return false
                if (state.optString("taskId") != taskId || state.optString("stage") != "collected") return false
                state.put("stage", "refreshed").put("progress", 100).put("refreshedAt", System.currentTimeMillis())
                all.put(accountId, state)
                prefs.edit().putString("airport_collection_state", all.toString()).commit()
            } catch (_: Exception) { false }
        }
        @JavascriptInterface fun finishAirportStatsRefresh(accountId: String, taskId: String): Boolean {
            return try {
                val all = JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
                val state = all.optJSONObject(accountId) ?: return false
                if (state.optString("taskId") != taskId || state.optString("stage") != "refreshed") return false
                state.put("stage", "complete").put("progress", 100)
                all.put(accountId, state)
                prefs.edit().putString("airport_collection_state", all.toString()).commit()
            } catch (_: Exception) { false }
        }

        @JavascriptInterface fun loadAirportSubscribeState(accountId: String): String =
            prefs.getString("subscribe_state_" + accountId, "{}") ?: "{}"

        @JavascriptInterface fun loadAirportSubscribeLogs(accountId: String): String =
            prefs.getString("subscribe_logs_" + accountId, "[]") ?: "[]"

        @JavascriptInterface fun copyText(text: String): Boolean {
            return try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("GL 订阅内容", text))
                runOnUiThread { android.widget.Toast.makeText(this@MainActivity, "订阅内容已复制", android.widget.Toast.LENGTH_SHORT).show() }
                true
            } catch (_: Exception) { false }
        }

        // Called only after the WebView has attempted to place the composed text
        // on the Android clipboard. Activation and clipboard success are tracked separately.
        @JavascriptInterface fun completeAirportSubscription(accountId: String, copied: Boolean, detail: String) {
            val now = System.currentTimeMillis()
            val key = "subscribe_state_" + accountId
            val state = try { JSONObject(prefs.getString(key, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            state.put("copyStatus", if (copied) "success" else "failed")
                .put("copyCompletedAt", now)
                .put("copyMessage", detail.take(180))
            val logsKey = "subscribe_logs_" + accountId
            val logs = try { JSONArray(prefs.getString(logsKey, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            logs.put(JSONObject().put("time", now)
                .put("result", if (copied) "success" else "copy_failed")
                .put("message", detail.take(180))
                .put("credentialStatus", state.optString("credentialStatus")))
            while (logs.length() > 100) logs.remove(0)
            prefs.edit().putString(key, state.toString()).putString(logsKey, logs.toString()).apply()
            appendMessageLog(if (copied) "operation" else "system",
                if (copied) "机场订阅链接复制成功" else "机场订阅已启用但复制失败",
                detail.take(180))
        }

        @JavascriptInterface fun loadSubscribeTemplate(): String = prefs.getString("subscribe_template", "") ?: ""
        @JavascriptInterface fun saveSubscribeTemplate(json: String): Boolean {
            if (json.isBlank() || json.length > 65536) return false
            return try {
                // Commit synchronously so the WebView only reports a save after Android
                // has durably accepted the complete multi-template payload.
                prefs.edit().putString("subscribe_template", json).commit()
            } catch (_: Exception) { false }
        }
        @JavascriptInterface fun copyAirportSubscription2(accountId: String) {
            synchronized(activationInProgress) {
                if (!activationInProgress.add(accountId)) {
                    runOnUiThread { showNotice("正在处理", "该账号已有一次订阅2任务正在运行") }
                    return
                }
            }
            runOnUiThread {
                try {
                    val accounts = JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]")
                    var item: JSONObject? = null
                    for (i in 0 until accounts.length()) {
                        val row = accounts.optJSONObject(i)
                        if (row?.optString("id") == accountId) { item = row; break }
                    }
                    val account = item ?: throw IllegalStateException("找不到机场账号")
                    val secrets = JSONObject(decryptAirportCredentials())
                    val secret = secrets.optJSONObject(accountId) ?: JSONObject()
                    val email = secret.optString("loginUser")
                    val password = secret.optString("loginPassword")
                    val url = account.optString("loginUrl").ifBlank { "https://rancho.mcwy.net/#/login" }
                    if (email.isBlank() || password.isBlank()) throw IllegalStateException("请先填写机场登录邮箱和密码")
                    val uri = android.net.Uri.parse(url)
                    if (uri.scheme != "https" || uri.host.isNullOrBlank()) throw IllegalStateException("机场登录地址必须是有效 HTTPS")
                    appendMessageLog("operation", "点击机场订阅2", account.optString("name"))
                    startActivityForResult(Intent(this@MainActivity, AirportCopyActivity::class.java)
                        .putExtra("url", url).putExtra("account_id", accountId)
                        .putExtra("account_email", email).putExtra("account_password", password), 8203)
                } catch (e: Exception) {
                    val msg = e.message ?: "无法启动订阅2"
                    appendMessageLog("system", "机场订阅2启动失败", msg)
                    showNotice("订阅2启动失败", msg)
                    synchronized(activationInProgress) { activationInProgress.remove(accountId) }
                    web.evaluateJavascript("window.onSubscription2Result&&window.onSubscription2Result(" +
                        JSONObject.quote(accountId) + ",false," + JSONObject.quote(msg) + ",'')", null)
                }
            }
        }
        @JavascriptInterface fun completeAirportSubscription2(accountId: String, copied: Boolean, detail: String) {
            val now = System.currentTimeMillis()
            val state = JSONObject().put("time", now).put("status", if (copied) "success" else "failed")
                .put("message", detail.take(180))
            prefs.edit().putString("subscribe2_state_" + accountId, state.toString()).apply()
            appendMessageLog(if (copied) "operation" else "system",
                if (copied) "机场订阅2复制成功" else "机场订阅2复制失败", detail.take(180))
        }

        @JavascriptInterface fun copyAirportSubscription(accountId: String) {
            synchronized(activationInProgress) {
                if (!activationInProgress.add(accountId)) {
                    runOnUiThread { showNotice("正在激活", "该账号已有一次订阅激活请求正在处理") }
                    return
                }
            }
            Thread {
                var diagnosticClient: V2BoardClient? = null
                try {
                    val accounts = JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]")
                    var account: JSONObject? = null
                    for (i in 0 until accounts.length()) {
                        val row = accounts.optJSONObject(i)
                        if (row?.optString("id") == accountId) { account = row; break }
                    }
                    val item = account ?: throw IllegalStateException("找不到机场账号")
                    val secrets = JSONObject(decryptAirportCredentials())
                    val secret = secrets.optJSONObject(accountId) ?: JSONObject()
                    val email = secret.optString("loginUser")
                    val password = secret.optString("loginPassword")
                    if (email.isBlank() || password.isBlank()) {
                        throw IllegalStateException("请先填写机场登录邮箱和密码")
                    }
                    val baseUrl = V2BoardClient.normalizeApiBase(item.optString("baseUrl"))
                    appendMessageLog("operation", "点击机场订阅", item.optString("name"))
                    diagnosticClient = V2BoardClient(baseUrl, email, password)
                    val activation = diagnosticClient!!.activateSubscribeCredential()
                    val subscribeUrl = activation.subscribeUrl
                    if (!subscribeUrl.startsWith("https://")) {
                        throw IllegalStateException("服务器返回的订阅地址不是 HTTPS")
                    }
                    persistSubscribeDiagnostic(accountId, diagnosticClient, "success")
                    val now = System.currentTimeMillis()
                    val tenMinuteDeadline = now + 10L * 60L * 1000L
                    val deadline = if (activation.expiresAtMillis > now)
                        minOf(tenMinuteDeadline, activation.expiresAtMillis) else tenMinuteDeadline
                    val state = JSONObject()
                        .put("activatedAt", now)
                        .put("validUntil", deadline)
                        .put("serverExpiresAt", activation.expiresAtMillis)
                        .put("serverMarkedUsed", activation.serverMarkedUsed)
                        .put("status", if (activation.serverMarkedUsed) "used" else "active")
                    val logsKey = "subscribe_logs_" + accountId
                    val logs = try { JSONArray(prefs.getString(logsKey, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
                    logs.put(JSONObject().put("time", now).put("result", "success"))
                    while (logs.length() > 100) logs.remove(0)
                    prefs.edit().putString("subscribe_state_" + accountId, state.toString())
                        .putString(logsKey, logs.toString()).apply()
                    appendMessageLog("operation", "机场订阅凭证已确认启用", item.optString("name"))
                    runOnUiThread {
                        // Return the real URL to the WebView; its selected template is
                        // composed there and copied through the copyText bridge.
                        val callback = "window.onSubscriptionReady && window.onSubscriptionReady(" +
                            org.json.JSONObject.quote(accountId) + "," +
                            org.json.JSONObject.quote(subscribeUrl) + ")"
                        web.evaluateJavascript(callback, null)
                        web.evaluateJavascript("window.refreshAirports && window.refreshAirports()", null)
                    }
                } catch (e: Exception) {
                    val now = System.currentTimeMillis()
                    val message = (e.message ?: "未知错误").replace(Regex("https?://\\S+"), "[链接已隐藏]").take(180)
                    persistSubscribeDiagnostic(accountId, diagnosticClient, "failed", message)
                    val state = JSONObject().put("attemptAt", now).put("status", "error").put("error", message)
                    prefs.edit().putString("subscribe_state_" + accountId, state.toString()).apply()
                    runOnUiThread {
                        showNotice("获取订阅链接失败", message)
                        val callback = "window.onSubscriptionResult && window.onSubscriptionResult(" +
                            org.json.JSONObject.quote(accountId) + ",false)"
                        web.evaluateJavascript(callback, null)
                        web.evaluateJavascript("window.refreshAirports && window.refreshAirports()", null)
                    }
                } finally {
                    synchronized(activationInProgress) { activationInProgress.remove(accountId) }
                }
            }.start()
        }
        @JavascriptInterface fun scanQr() {
            runOnUiThread {
                try { IntentIntegrator(this@MainActivity).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE).setPrompt("扫描电视或设备上的登录二维码").setBeepEnabled(false).setOrientationLocked(false).initiateScan() }
                catch (_: Exception) { showNotice("扫码暂不可用", "请检查相机权限后重试") }
            }
        }
        @JavascriptInterface fun openExternal(url: String) {
            runOnUiThread {
                try {
                    val uri = android.net.Uri.parse(url)
                    if (uri.scheme == "https" || uri.scheme == "http") startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
                } catch (_: Exception) {}
            }
        }
        @JavascriptInterface fun showNotice(title: String, message: String) {
            val n = NotificationCompat.Builder(this@MainActivity, "gl_airport")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % 100000).toInt(), n)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        if (requestCode == 8301) {
            val json = pendingBackupJson
            pendingBackupJson = null
            val uri = data?.data
            if (resultCode == Activity.RESULT_OK && uri != null && json != null) {
                try {
                    contentResolver.openOutputStream(uri, "w")?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: throw IllegalStateException("无法写入所选文件")
                    android.widget.Toast.makeText(this, "备份已保存", android.widget.Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    android.widget.Toast.makeText(this, "备份保存失败：" + (e.message ?: "未知错误"), android.widget.Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        if (requestCode == 8302) {
            val callback = backupFileChooserCallback
            backupFileChooserCallback = null
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            callback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
            return
        }
        if (requestCode == 8203) {
            val accountId = data?.getStringExtra("account_id").orEmpty()
            val success = resultCode == Activity.RESULT_OK
            val url = data?.getStringExtra("subscribe_url").orEmpty()
            val message = data?.getStringExtra("message").orEmpty()
            synchronized(activationInProgress) { activationInProgress.remove(accountId) }
            if (accountId.isNotBlank()) {
                val callback = "window.onSubscription2Result&&window.onSubscription2Result(" +
                    JSONObject.quote(accountId) + "," + success + "," +
                    JSONObject.quote(message) + "," + JSONObject.quote(url) + ")"
                web.evaluateJavascript(callback, null)
            }
            return
        }
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null && result.contents != null) {
            val value = result.contents
            web.evaluateJavascript("window.onQrScanned && window.onQrScanned(" + org.json.JSONObject.quote(value) + ")", null)
        } else super.onActivityResult(requestCode, resultCode, data)
    }

    private var lastBackPressedAt = 0L

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (::web.isInitialized) {
            web.evaluateJavascript("window.handleAndroidBack ? window.handleAndroidBack() : false") { result ->
                if (result == "true") return@evaluateJavascript
                val now = System.currentTimeMillis()
                if (now - lastBackPressedAt < 2000L) {
                    finish()
                } else {
                    lastBackPressedAt = now
                    android.widget.Toast.makeText(this, "再按一次返回键退出应用", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            super.onBackPressed()
        }
    }
}
