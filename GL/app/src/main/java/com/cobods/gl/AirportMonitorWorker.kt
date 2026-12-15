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
        val taskId = inputData.getString("taskId").orEmpty()
        if (!prefs.getBoolean("airport_monitor_enabled", true)) {
            finishManualTask(prefs, taskId, "机场监控已关闭，采集任务终止")
            return Result.success()
        }
        val accounts = try { JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val secrets = try { JSONObject(decryptAirportCredentials(prefs)) } catch (_: Exception) { JSONObject() }
        val stats = try { JSONObject(prefs.getString("airport_stats", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val now = System.currentTimeMillis()
        val beijingZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = beijingZone }.format(Date(now))
        val hour = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).apply { timeZone = beijingZone }.format(Date(now))
        var changed = false
        var hadFailures = false
        val targetAccountId = inputData.getString("accountId").orEmpty()
        val failedMessages = linkedMapOf<String, String>()

        for (i in 0 until accounts.length()) {
            if (isStopped) {
                finishManualTask(prefs, taskId, "采集任务被系统停止")
                return Result.success()
            }
            if (taskId.isNotBlank() && prefs.getString("active_manual_collection_task", "") != taskId) return Result.success()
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
                if (isStopped) {
                    finishManualTask(prefs, taskId, "采集任务被系统停止")
                    return Result.success()
                }
                if (taskId.isNotBlank() && prefs.getString("active_manual_collection_task", "") != taskId) return Result.success()
                val subscribeResponse = client.getSubscribe()
                appendApiDiagnostic(prefs, account.optString("name", "机场账号"), client.getLastDiagnostic())
                val summary = client.parseSubscribe(subscribeResponse)
                if (taskId.isNotBlank()) updateCollectionState(prefs, id, taskId, "collecting", 30)
                val usedGb = summary.usedBytes / 1_073_741_824.0
                val totalGb = summary.totalBytes / 1_073_741_824.0
                val remainingGb = summary.remainingBytes / 1_073_741_824.0
                val percent = if (summary.totalBytes <= 0L) 0.0 else summary.usedBytes.toDouble() / summary.totalBytes.toDouble() * 100.0

                val previous = record.optDouble("lastUsedGb", -1.0)
                val delta = if (previous < 0.0) 0.0 else if (usedGb >= previous) usedGb - previous else usedGb
                val uploadGb = summary.uploadBytes / 1_073_741_824.0
                val downloadGb = summary.downloadBytes / 1_073_741_824.0
                val previousUpload = record.optDouble("lastUploadGb", -1.0)
                val previousDownload = record.optDouble("lastDownloadGb", -1.0)
                val uploadDelta = if (previousUpload < 0.0) 0.0 else if (uploadGb >= previousUpload) uploadGb - previousUpload else uploadGb
                val downloadDelta = if (previousDownload < 0.0) 0.0 else if (downloadGb >= previousDownload) downloadGb - previousDownload else downloadGb
                var hourTraffic = record.optJSONArray("hourTraffic") ?: JSONArray()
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
                val hourFormatter = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai") }
                val hourOfDayFormatter = SimpleDateFormat("HH", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai") }
                val hourOfDay = hourOfDayFormatter.format(Date(now)).toInt()
                val bucket = when (hourOfDay) { in 0..7 -> "night"; in 8..15 -> "day"; else -> "evening" }
                buckets.put(bucket, buckets.optDouble(bucket, 0.0) + delta)
                val existingHourIndex = (0 until hourTraffic.length()).firstOrNull {
                    hourTraffic.optJSONObject(it)?.optString("hour") == hour
                }
                val hourRow = if (existingHourIndex != null) hourTraffic.optJSONObject(existingHourIndex)!!
                    else JSONObject().put("hour", hour).also { hourTraffic.put(it) }
                hourRow.put("uploadGb", hourRow.optDouble("uploadGb", 0.0) + uploadDelta)
                    .put("downloadGb", hourRow.optDouble("downloadGb", 0.0) + downloadDelta)
                    .put("totalGb", hourRow.optDouble("totalGb", 0.0) + uploadDelta + downloadDelta)
                while (hourTraffic.length() > 48) hourTraffic.remove(0)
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

                val trafficResponse = client.getTrafficLog()
                appendApiDiagnostic(prefs, account.optString("name", "机场账号"), client.getLastDiagnostic())
                val daily = client.parseDailyTraffic(trafficResponse)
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
                    val ordersResponse = client.getOrders()
                    appendApiDiagnostic(prefs, account.optString("name", "机场账号"), client.getLastDiagnostic())
                    val paidOrders = client.parsePaidOrders(ordersResponse)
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
                    val orderDiagnostic = client.getLastDiagnostic()
                    if (orderDiagnostic.optString("result") == "http_success") {
                        orderDiagnostic.put("result", "failed")
                            .put("failureStage", "orders_processing")
                            .put("errorMessage", ordersError)
                            .put("exceptionClass", orderError.javaClass.simpleName)
                    }
                    appendApiDiagnostic(prefs, account.optString("name", "机场账号"), orderDiagnostic)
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
                if (isStopped) {
                    finishManualTask(prefs, taskId, "采集任务被系统停止")
                    return Result.success()
                }
                if (taskId.isNotBlank() && prefs.getString("active_manual_collection_task", "") != taskId) return Result.success()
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
                    if (isStopped) {
                        finishManualTask(prefs, taskId, "采集任务被系统停止")
                        return Result.success()
                    }
                    if (prefs.getString("active_manual_collection_task", "") != taskId) return Result.success()
                    if (!prefs.edit().putString("airport_stats", stats.toString()).commit()) {
                        throw IllegalStateException("本地统计保存失败")
                    }
                    updateCollectionState(prefs, id, taskId, "collected", 90)
                }
            } catch (e: Exception) {
                if (isStopped) {
                    finishManualTask(prefs, taskId, "采集任务被系统停止")
                    return Result.success()
                }
                if (taskId.isNotBlank() && prefs.getString("active_manual_collection_task", "") != taskId) return Result.success()
                hadFailures = true
                val message = e.message ?: "未知错误"
                val diagnostic = apiClient?.getLastDiagnostic() ?: JSONObject()
                    .put("httpStatus", "CLIENT_ERROR").put("endpoint", "请求尚未发出")
                    .put("method", "—").put("contentType", "—").put("responseType", "CLIENT")
                    .put("responsePreview", message.take(1200)).put("checkedAt", now)
                if (diagnostic.optString("responsePreview").isBlank()) diagnostic.put("responsePreview", message.take(1200))
                if (diagnostic.optString("result") == "http_success") {
                    diagnostic.put("result", "failed")
                        .put("failureStage", "client_processing")
                        .put("errorMessage", message.take(240))
                        .put("exceptionClass", e.javaClass.simpleName)
                }
                record.put("status", "采集失败").put("error", message).put("returnCode", diagnostic).put("lastAttempt", now)
                appendLog(record, now, "采集失败", message)
                appendGlobalMessage(prefs, "system", "机场数据采集失败 · " + account.optString("name", "机场账号"), message)
                val diagnosticDetail = buildString {
                    append(diagnostic.optString("method")).append(" ").append(diagnostic.optString("endpoint"))
                    if (diagnostic.optString("httpStatus").isNotBlank()) append(" · HTTP ").append(diagnostic.optString("httpStatus"))
                    val elapsed = diagnostic.optLong("elapsedMs", -1L)
                    if (elapsed >= 0L) append(" · ").append(elapsed).append("ms")
                    val stage = diagnostic.optString("failureStage").ifBlank { diagnostic.optString("phase") }
                    if (stage.isNotBlank()) append(" · 阶段：").append(stage)
                    append(" · ").append(message.take(180))
                }
                appendGlobalMessage(prefs, "scrape", "机场接口请求失败 · " + account.optString("name", "机场账号"),
                    diagnosticDetail, diagnostic.optString("httpStatus"), diagnostic.optString("responsePreview"))
                stats.put(id, record)
                changed = true
                if (taskId.isNotBlank()) failedMessages[id] = message
            }
        }
        if (changed) prefs.edit().putString("airport_stats", stats.toString()).commit()
        if (taskId.isNotBlank()) {
            failedMessages.forEach { (id, message) -> updateCollectionState(prefs, id, taskId, "failed", 0, message) }
            finishManualTask(prefs, taskId, "采集任务已结束，但该账号没有返回最终结果")
        }
        // Periodic collection retries partial failures; manual tasks report failures directly.
        return if (hadFailures && taskId.isBlank()) Result.retry() else Result.success()
    }

    private fun finishManualTask(
        prefs: android.content.SharedPreferences,
        taskId: String,
        unfinishedMessage: String
    ) {
        if (taskId.isBlank()) return
        var shouldResumeHourly = false
        synchronized(collectionStateLock) {
            try {
                if (prefs.getString("active_manual_collection_task", "") != taskId) return
                val all = JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
                val keys = all.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val state = all.optJSONObject(id) ?: continue
                    if (state.optString("taskId") != taskId) continue
                    if (state.optString("stage") in setOf("queued", "collecting")) {
                        state.put("stage", "failed").put("progress", 0)
                            .put("error", unfinishedMessage.take(300))
                            .put("updatedAt", System.currentTimeMillis())
                    }
                }
                shouldResumeHourly = prefs.getBoolean("airport_monitor_enabled", true)
                prefs.edit().putString("airport_collection_state", all.toString())
                    .remove("active_manual_collection_task").commit()
            } catch (_: Exception) { }
        }
        if (shouldResumeHourly) {
            val periodic = androidx.work.PeriodicWorkRequestBuilder<AirportMonitorWorker>(1, java.util.concurrent.TimeUnit.HOURS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 15, java.util.concurrent.TimeUnit.MINUTES)
                .build()
            androidx.work.WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
                "gl_airport_hourly", androidx.work.ExistingPeriodicWorkPolicy.UPDATE, periodic
            )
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
                if (prefs.getString("active_manual_collection_task", "") != taskId) return
                val all = JSONObject(prefs.getString("airport_collection_state", "{}") ?: "{}")
                val state = JSONObject()
                    .put("taskId", taskId)
                    .put("stage", stage)
                    .put("progress", progress)
                    .put("updatedAt", System.currentTimeMillis())
                    .put("error", error.take(300))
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

    private fun appendApiDiagnostic(
        prefs: android.content.SharedPreferences,
        accountName: String,
        diagnostic: JSONObject
    ) {
        val method = diagnostic.optString("method", "—")
        val endpoint = diagnostic.optString("endpoint", "未知接口")
        val result = diagnostic.optString("result", "unknown")
        val elapsed = diagnostic.optLong("elapsedMs", -1L)
        val stage = diagnostic.optString("failureStage").ifBlank { diagnostic.optString("phase") }
        val detail = buildString {
            append(method).append(" ").append(endpoint)
            append(" · ").append(result)
            if (elapsed >= 0L) append(" · ").append(elapsed).append("ms")
            if (stage.isNotBlank()) append(" · 阶段：").append(stage)
            val error = diagnostic.optString("errorMessage")
            if (error.isNotBlank()) append(" · ").append(error.take(180))
        }
        appendGlobalMessage(prefs, "scrape", "机场接口请求 · " + accountName,
            detail, diagnostic.optString("httpStatus"), diagnostic.optString("responsePreview"))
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