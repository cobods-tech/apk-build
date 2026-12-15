package com.cobods.gl

import android.content.Context
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hourly V2Board collector. Account credentials are decrypted only in memory;
 * each account gets its own V2BoardClient/auth_data lifecycle.
 */
class AirportMonitorWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("gl_data", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("airport_monitor_enabled", true)) return Result.success()
        val accounts = try { JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val secrets = try { JSONObject(decryptAirportCredentials(prefs)) } catch (_: Exception) { JSONObject() }
        val stats = try { JSONObject(prefs.getString("airport_stats", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val now = System.currentTimeMillis()
        val beijingZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = beijingZone }.format(Date(now))
        val hour = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).apply { timeZone = beijingZone }.format(Date(now))
        var changed = false
        var hadFailures = false
        val taskId = inputData.getString("taskId").orEmpty()
        val targetAccountId = inputData.getString("accountId").orEmpty()
        val failedMessages = linkedMapOf<String, String>()

        for (i in 0 until accounts.length()) {
            val account = accounts.optJSONObject(i) ?: continue
            if (!account.optBoolean("enabled", true)) continue
            val id = account.optString("id", i.toString())
            if (targetAccountId.isNotBlank() && id != targetAccountId) continue
            if (taskId.isNotBlank()) updateCollectionState(prefs, id, taskId, "collecting", 8)
            val record = stats.optJSONObject(id) ?: JSONObject()
            var apiClient: V2BoardClient? = null
            try {
                val secret = secrets.optJSONObject(id) ?: JSONObject()
                val email = secret.optString("loginUser")
                val password = secret.optString("loginPassword")
                if (email.isBlank() || password.isBlank()) {
                    throw IllegalStateException("请先填写机场登录邮箱和密码")
                }
                val baseUrl = V2BoardClient.normalizeApiBase(account.optString("baseUrl"))
                val client = V2BoardClient(baseUrl, email, password)
                apiClient = client
                val summary = client.parseSubscribe(client.getSubscribe())
                if (taskId.isNotBlank()) updateCollectionState(prefs, id, taskId, "collecting", 30)
                val usedGb = summary.usedBytes / 1_073_741_824.0
                val totalGb = summary.totalBytes / 1_073_741_824.0
                val remainingGb = summary.remainingBytes / 1_073_741_824.0
                val percent = if (summary.totalBytes <= 0L) 0.0 else summary.usedBytes.toDouble() / summary.totalBytes.toDouble() * 100.0

                // Scheduled quota snapshots: previous 01:05 -> current 02:05 is displayed as 01:00.
                var hourTraffic = record.optJSONArray("hourTraffic") ?: JSONArray()
                if (inputData.getBoolean("hourlySample", false)) {
                    val previousRemaining = record.optDouble("hourlyRemainingGb", -1.0)
                    val previousSampleAt = record.optLong("hourlySampleAt", 0L)
                    if (previousRemaining >= 0.0 && previousSampleAt > 0L) {
                        val consumed = previousRemaining - remainingGb
                        val label = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US)
                            .apply { timeZone = beijingZone }.format(Date(previousSampleAt))
                        val row = JSONObject()
                            .put("hour", label)
                            .put("totalGb", if (consumed >= 0.0) consumed else 0.0)
                            .put("startRemainingGb", previousRemaining)
                            .put("endRemainingGb", remainingGb)
                            .put("sampleStatus", if (consumed >= 0.0) "complete" else "quota_changed")
                            .put("sampleStartAt", previousSampleAt)
                            .put("sampleEndAt", now)
                        val oldIndex = (0 until hourTraffic.length()).firstOrNull {
                            hourTraffic.optJSONObject(it)?.optString("hour") == label
                        }
                        if (oldIndex != null) hourTraffic.put(oldIndex, row) else hourTraffic.put(row)
                        while (hourTraffic.length() > 48) hourTraffic.remove(0)
                    }
                    record.put("hourlyRemainingGb", remainingGb).put("hourlySampleAt", now)
                }

                val previous = record.optDouble("lastUsedGb", -1.0)
                val delta = if (previous < 0.0) 0.0 else if (usedGb >= previous) usedGb - previous else usedGb
                val uploadGb = summary.uploadBytes / 1_073_741_824.0
                val downloadGb = summary.downloadBytes / 1_073_741_824.0
                val previousUpload = record.optDouble("lastUploadGb", -1.0)
                val previousDownload = record.optDouble("lastDownloadGb", -1.0)
                val uploadDelta = if (previousUpload < 0.0) 0.0 else if (uploadGb >= previousUpload) uploadGb - previousUpload else uploadGb
                val downloadDelta = if (previousDownload < 0.0) 0.0 else if (downloadGb >= previousDownload) downloadGb - previousDownload else downloadGb
                var todayGb = record.optDouble("todayGb", 0.0)
                var todayUploadGb = record.optDouble("todayUploadGb", 0.0)
                var todayDownloadGb = record.optDouble("todayDownloadGb", 0.0)
                var yesterdayGb = record.optDouble("yesterdayGb", 0.0)
                var buckets = record.optJSONObject("todayBuckets") ?: JSONObject()
                val oldDay = record.optString("day")
                if (oldDay != day) {
                    yesterdayGb = if (oldDay == previousDay(day)) todayGb else 0.0
                    todayGb = 0.0
                    todayUploadGb = 0.0
                    todayDownloadGb = 0.0
                    buckets = JSONObject()
                }
                todayGb += delta
                todayUploadGb += uploadDelta
                todayDownloadGb += downloadDelta
                val hourOfDayFormatter = SimpleDateFormat("HH", Locale.US).apply { timeZone = beijingZone }
                val hourOfDay = hourOfDayFormatter.format(Date(now)).toInt()
                val bucket = when (hourOfDay) { in 0..7 -> "night"; in 8..15 -> "day"; else -> "evening" }
                buckets.put(bucket, buckets.optDouble(bucket, 0.0) + delta)
                val hourUsage = (if (record.optString("hourKey") == hour) record.optDouble("hourUsageGb", 0.0) else 0.0) + delta
                val limit = account.optDouble("hourlyLimit", 100.0).coerceAtLeast(0.1)
                if (hourUsage >= limit && record.optString("alertedHour") != hour) {
                    appendGlobalMessage(prefs, "system", "机场流量达到提醒阈值", account.optString("name", "机场账号") + " 本小时消耗 " + String.format(Locale.US, "%.2f", hourUsage) + " GB");
                    val notification = NotificationCompat.Builder(applicationContext, "gl_airport")
                        .setSmallIcon(android.R.drawable.ic_dialog_alert)
                        .setContentTitle("机场流量达到提醒阈值")
                        .setContentText(account.optString("name", "机场账号") + " 本小时检测消耗 " + String.format(Locale.US, "%.2f", hourUsage) + " GB，阈值 " + limit + " GB")
                        .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
                    (applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).notify(id.hashCode(), notification)
                    record.put("alertedHour", hour)
                }

                val daily = client.parseDailyTraffic(client.getTrafficLog())
                if (taskId.isNotBlank()) updateCollectionState(prefs, id, taskId, "collecting", 55)
                // Prefer the provider's authoritative per-day totals for today/yesterday.
                // The local sampler is only a fallback when the API has no row for that date.
                val yesterdayDate = previousDay(day)
                daily.filter { it.date == day }.takeIf { it.isNotEmpty() }?.let { rows ->
                    todayGb = rows.sumOf { it.chargedBytes } / 1_073_741_824.0
                }
                daily.filter { it.date == yesterdayDate }.takeIf { it.isNotEmpty() }?.let { rows ->
                    yesterdayGb = rows.sumOf { it.chargedBytes } / 1_073_741_824.0
                }
                yesterdayGb = yesterdayGb.coerceAtLeast(0.0)
                todayGb = todayGb.coerceAtLeast(0.0)
                val historicalGb = (usedGb - yesterdayGb - todayGb).coerceAtLeast(0.0)
                val dailyJson = JSONArray()
                var ordersJson = record.optJSONArray("orders") ?: JSONArray()
                var ordersError = ""
                try {
                    val paidOrders = client.parsePaidOrders(client.getOrders())
                    ordersJson = JSONArray()
                    paidOrders.orders.forEach { order ->
                        val paidAt = if (order.raw.optLong("paid_at", 0L) > 0L) order.raw.optLong("paid_at")
                            else order.raw.optLong("created_at", 0L)
                        val date = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                            timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
                        }.format(Date(paidAt * 1000L))
                        ordersJson.put(JSONObject()
                            .put("date", date)
                            .put("timestamp", paidAt)
                            .put("amountYuan", order.amountYuan.toDoubleOrNull() ?: 0.0)
                            .put("status", 3))
                    }
                    while (ordersJson.length() > 500) ordersJson.remove(0)
                } catch (orderError: Exception) {
                    ordersError = (orderError.message ?: "订单接口读取失败").take(180)
                }
                if (taskId.isNotBlank()) updateCollectionState(prefs, id, taskId, "collecting", 82)
                daily.take(30).forEach { row ->
                    dailyJson.put(JSONObject().put("date", row.date).put("uploadBytes", row.uploadBytes)
                        .put("downloadBytes", row.downloadBytes).put("chargedBytes", row.chargedBytes)
                        .put("rate1UploadBytes", row.rate1UploadBytes).put("rate1DownloadBytes", row.rate1DownloadBytes)
                        .put("rate2UploadBytes", row.rate2UploadBytes).put("rate2DownloadBytes", row.rate2DownloadBytes)
                        .put("rate3UploadBytes", row.rate3UploadBytes).put("rate3DownloadBytes", row.rate3DownloadBytes)
                        .put("displayUsage", row.displayUsage).put("unit", row.unit))
                }
                record.put("lastUsedGb", usedGb).put("totalGb", totalGb).put("remainingGb", remainingGb)
                    .put("usedPercent", percent).put("expiresText", summary.expiresText)
                    .put("todayGb", todayGb).put("yesterdayGb", yesterdayGb).put("todayBuckets", buckets)
                    .put("historyGb", historicalGb)
                    .put("lastUploadGb", uploadGb).put("lastDownloadGb", downloadGb)
                    .put("hourTraffic", hourTraffic)
                    .put("dailyTraffic", dailyJson).put("orders", ordersJson).put("ordersError", ordersError).put("returnCode", client.getLastDiagnostic()).put("day", day).put("hourKey", hour)
                    .put("hourUsageGb", hourUsage).put("lastDeltaGb", delta).put("lastCheck", now)
                    .put("status", "正常").put("error", "")
                appendLog(record, now, "正常", "套餐数据已更新；本次新增 " + String.format(Locale.US, "%.3f", delta) + " GB")
                appendGlobalMessage(prefs, "operation", "自动抓取机场数据", account.optString("name", "机场账号") + " · 新增 " + String.format(Locale.US, "%.3f", delta) + " GB")
                val okDiag = client.getLastDiagnostic()
                appendGlobalMessage(prefs, "scrape", "机场接口抓取完成 · " + account.optString("name", "机场账号"),
                    okDiag.optString("method") + " " + okDiag.optString("endpoint"),
                    okDiag.optString("httpStatus"), okDiag.optString("responsePreview"))
                stats.put(id, record)
                changed = true
                if (taskId.isNotBlank()) {
                    if (!prefs.edit().putString("airport_stats", stats.toString()).commit()) {
                        throw IllegalStateException("本地统计保存失败")
                    }
                    updateCollectionState(prefs, id, taskId, "collected", 90)
                    waitForPanelRefresh(prefs, id, taskId)
                    try { Thread.sleep(1_000L) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
                }
            } catch (e: Exception) {
                hadFailures = true
                val message = e.message ?: "未知错误"
                val diagnostic = apiClient?.getLastDiagnostic() ?: JSONObject()
                    .put("httpStatus", "CLIENT_ERROR").put("endpoint", "请求尚未发出")
                    .put("method", "—").put("contentType", "—").put("responseType", "CLIENT")
                    .put("responsePreview", message.take(1200)).put("checkedAt", now)
                if (diagnostic.optString("responsePreview").isBlank()) diagnostic.put("responsePreview", message.take(1200))
                record.put("status", "采集失败").put("error", message).put("returnCode", diagnostic).put("lastAttempt", now)
                appendLog(record, now, "采集失败", message)
                appendGlobalMessage(prefs, "system", "机场数据采集失败 · " + account.optString("name", "机场账号"), message)
                appendGlobalMessage(prefs, "scrape", "机场接口请求失败 · " + account.optString("name", "机场账号"),
                    diagnostic.optString("method") + " " + diagnostic.optString("endpoint"),
                    diagnostic.optString("httpStatus"), diagnostic.optString("responsePreview"))
                stats.put(id, record)
                changed = true
                if (taskId.isNotBlank()) failedMessages[id] = message
            }
        }
        if (changed) prefs.edit().putString("airport_stats", stats.toString()).commit()
        if (taskId.isNotBlank()) {
            failedMessages.forEach { (id, message) -> updateCollectionState(prefs, id, taskId, "failed", 0, message) }
        }
        // Periodic collection retries partial failures; manual tasks report the failure to the UI
        // so the account can be retried explicitly without a hidden background retry changing its state.
        return if (hadFailures && taskId.isBlank()) Result.retry() else Result.success()
    }

    private fun waitForPanelRefresh(
        prefs: android.content.SharedPreferences,
        accountId: String,
        taskId: String
    ) {
        // Wait briefly for the WebView to acknowledge this account's panel refresh.
        // If Android suspends the UI, the worker must not remain blocked indefinitely.
        val deadline = System.currentTimeMillis() + 8_000L
        while (System.currentTimeMillis() < deadline && !isStopped) {
            val stage = try {
                JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
                    .optJSONObject(accountId)?.takeIf { it.optString("taskId") == taskId }
                    ?.optString("stage").orEmpty()
            } catch (_: Exception) { "" }
            if (stage == "complete" || stage == "failed") return
            try { Thread.sleep(120L) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun updateCollectionState(
        prefs: android.content.SharedPreferences,
        accountId: String,
        taskId: String,
        stage: String,
        progress: Int,
        error: String = ""
    ) {
        synchronized(collectionStateLock) {
            try {
                val all = JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
                val now = System.currentTimeMillis()
                val previous = all.optJSONObject(accountId)?.takeIf { it.optString("taskId") == taskId } ?: JSONObject()
                val state = JSONObject()
                    .put("taskId", taskId)
                    .put("stage", stage)
                    .put("progress", progress)
                    .put("updatedAt", now)
                    .put("error", error.take(300))
                listOf("collectStartedAt", "collectedAt", "refreshedAt", "completedAt", "failedAt").forEach { key ->
                    if (previous.has(key)) state.put(key, previous.opt(key))
                }
                if (stage == "collecting" && !state.has("collectStartedAt")) state.put("collectStartedAt", now)
                if (stage == "collected") state.put("collectedAt", now)
                if (stage == "failed") state.put("failedAt", now)
                all.put(accountId, state)
                prefs.edit().putString("airport_collection_state", all.toString()).commit()
            } catch (_: Exception) { }
        }
    }

    companion object {
        private val collectionStateLock = Any()
    }

    private fun decryptAirportCredentials(prefs: android.content.SharedPreferences): String {
        val packed = prefs.getString("airport_credentials_enc", null) ?: return "{}"
        val bytes = Base64.decode(packed, Base64.NO_WRAP)
        require(bytes.size > 12) { "机场凭据数据无效" }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey("gl_streaming_accounts_key", null) as? SecretKey
            ?: throw IllegalStateException("本机加密密钥不存在")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }

    private fun previousDay(day: String): String {
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai") }
        val d = f.parse(day) ?: Date()
        return f.format(Date(d.time - 24L * 60L * 60L * 1000L))
    }

    private fun appendGlobalMessage(prefs: android.content.SharedPreferences, type: String, title: String,
                                    detail: String, httpStatus: String = "", preview: String = "") {
        try {
            val rows = JSONArray(prefs.getString("message_logs", "[]") ?: "[]")
            rows.put(JSONObject().put("type", type).put("title", title).put("detail", detail.take(1200))
                .put("time", System.currentTimeMillis()).put("httpStatus", httpStatus).put("preview", preview.take(2400)))
            while (rows.length() > 500) rows.remove(0)
            prefs.edit().putString("message_logs", rows.toString()).apply()
        } catch (_: Exception) { }
    }

    private fun appendLog(record: JSONObject, timestamp: Long, status: String, message: String) {
        val logs = record.optJSONArray("logs") ?: JSONArray()
        logs.put(JSONObject().put("time", timestamp).put("status", status).put("message", message))
        while (logs.length() > 30) logs.remove(0)
        record.put("logs", logs)
    }
}