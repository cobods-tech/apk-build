package com.cobods.gl

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class AirportMonitorWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("gl_data", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("airport_monitor_enabled", true)) return Result.success()
        val accounts = try { org.json.JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]") } catch (_: Exception) { org.json.JSONArray() }
        val stats = try { JSONObject(prefs.getString("airport_stats", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val now = System.currentTimeMillis()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val hour = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).format(Date(now))
        var changed = false

        for (i in 0 until accounts.length()) {
            val account = accounts.optJSONObject(i) ?: continue
            if (!account.optBoolean("enabled", true)) continue
            val endpoint = account.optString("url").trim().ifEmpty { if (account.optString("loginUrl").contains("rancho.mcwy.net", true)) "https://rancho.mcwy.net/api/v1/user/getSubscribe" else "" }
            if (endpoint.isEmpty() || !(endpoint.startsWith("https://") || endpoint.startsWith("http://"))) continue
            val id = account.optString("id", i.toString())
            val record = stats.optJSONObject(id) ?: JSONObject()
            try {
                val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 15000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                    val token = account.optString("token")
                    if (token.isNotBlank()) setRequestProperty("Authorization", if (token.startsWith("Bearer ", true)) token else "Bearer $token")
                }
                val code = connection.responseCode
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val header = connection.getHeaderField("subscription-userinfo").orEmpty()
                connection.disconnect()
                val data = JSONObject(body)
                val headerValues = parseSubscriptionHeader(header)
                val usedRaw = readNumber(data, account.optString("usedPath"), arrayOf("used", "usedTraffic", "total_used", "upload_download", "data.used", "data.total_used"))
                    ?: if (headerValues.containsKey("used")) headerValues["used"] else sumUploadDownload(data)
                val totalRaw = readNumber(data, account.optString("totalPath"), arrayOf("total", "traffic", "totalTraffic", "quota", "transfer_enable", "data.total", "data.transfer_enable"))
                    ?: headerValues["total"]
                if (usedRaw == null || totalRaw == null || totalRaw <= 0.0) throw IllegalArgumentException("JSON中未识别到已用/总量字段")
                val autoBytes = headerValues.containsKey("used") || hasByteFields(data)
                val configuredUnit = account.optString("unit", "AUTO").ifBlank { "AUTO" }
                val unit = if (configuredUnit.equals("AUTO", true)) { if (autoBytes) "BYTES" else "GB" } else configuredUnit
                val usedGb = toGb(usedRaw, unit)
                val totalGb = toGb(totalRaw, unit)
                val previous = record.optDouble("lastUsedGb", -1.0)
                // 累计值清零/重置时不产生负数；本次增量从当前值重新起算。
                val delta = if (previous < 0.0) 0.0 else if (usedGb >= previous) usedGb - previous else usedGb
                var todayGb = record.optDouble("todayGb", 0.0)
                var yesterdayGb = record.optDouble("yesterdayGb", 0.0)
                var buckets = record.optJSONObject("todayBuckets") ?: JSONObject()
                val oldDay = record.optString("day")
                if (oldDay != day) {
                    yesterdayGb = if (oldDay.isNotBlank() && oldDay == previousDay(day)) todayGb else 0.0
                    todayGb = 0.0
                    buckets = JSONObject()
                }
                todayGb += delta
                val hourOfDay = SimpleDateFormat("HH", Locale.US).format(Date(now)).toInt()
                val bucket = when (hourOfDay) { in 0..7 -> "night"; in 8..15 -> "day"; else -> "evening" }
                buckets.put(bucket, buckets.optDouble(bucket, 0.0) + delta)
                var hourUsage = if (record.optString("hourKey") == hour) record.optDouble("hourUsageGb", 0.0) else 0.0
                hourUsage += delta
                val limit = account.optDouble("hourlyLimit", 100.0).coerceAtLeast(0.1)
                val alreadyAlerted = record.optString("alertedHour") == hour
                if (hourUsage >= limit && !alreadyAlerted) {
                    val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    val notification = NotificationCompat.Builder(applicationContext, "gl_airport")
                        .setSmallIcon(android.R.drawable.ic_dialog_alert)
                        .setContentTitle("机场流量达到提醒阈值")
                        .setContentText(account.optString("name", "机场账号") + " 本小时检测消耗 " + String.format(Locale.US, "%.2f", hourUsage) + " GB，阈值 " + limit + " GB")
                        .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
                    manager.notify(id.hashCode(), notification)
                    record.put("alertedHour", hour)
                }
                record.put("lastUsedGb", usedGb).put("totalGb", totalGb)
                    .put("todayGb", todayGb).put("yesterdayGb", yesterdayGb)
                    .put("todayBuckets", buckets).put("historyGb", (usedGb - todayGb - yesterdayGb).coerceAtLeast(0.0))
                    .put("day", day).put("hourKey", hour).put("hourUsageGb", hourUsage)
                    .put("lastDeltaGb", delta).put("lastCheck", now)
                    .put("status", "正常").put("error", "")
                appendLog(record, now, "正常", "新增 " + String.format(Locale.US, "%.3f", delta) + " GB")
                stats.put(id, record)
                changed = true
            } catch (e: Exception) {
                record.put("status", "采集失败").put("error", e.message ?: "未知错误").put("lastAttempt", now)
                appendLog(record, now, "采集失败", e.message ?: "未知错误")
                stats.put(id, record)
                changed = true
            }
        }
        if (changed) prefs.edit().putString("airport_stats", stats.toString()).apply()
        return Result.success()
    }

    private fun previousDay(day: String): String {
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val d = f.parse(day) ?: Date()
        return f.format(Date(d.time - 24L * 60L * 60L * 1000L))
    }

    private fun toGb(value: Double, unit: String): Double = when (unit.uppercase(Locale.US)) {
        "BYTES", "AUTO" -> value / 1_073_741_824.0
        "MB" -> value / 1024.0
        else -> value
    }

    private fun readNumber(root: JSONObject, configuredPath: String, candidates: Array<String>): Double? {
        val paths = (listOf(configuredPath.trim()).filter { it.isNotEmpty() } + candidates.toList())
        for (path in paths) {
            var current: Any? = root
            for (part in path.split(".")) current = (current as? JSONObject)?.opt(part)
            val n = when (current) {
                is Number -> current.toDouble()
                is String -> current.toDoubleOrNull()
                else -> null
            }
            if (n != null && n >= 0.0) return n
        }
        return null
    }

    private fun sumUploadDownload(root: JSONObject): Double? {
        val upload = readNumber(root, "", arrayOf("upload", "data.upload", "u", "data.u"))
        val download = readNumber(root, "", arrayOf("download", "data.download", "d", "data.d"))
        return if (upload != null && download != null) upload + download else null
    }

    private fun hasByteFields(root: JSONObject): Boolean {
        return readNumber(root, "", arrayOf("transfer_enable", "data.transfer_enable", "u", "data.u", "d", "data.d")) != null
    }

    private fun appendLog(record: JSONObject, timestamp: Long, status: String, message: String) {
        val logs = record.optJSONArray("logs") ?: org.json.JSONArray()
        logs.put(JSONObject().put("time", timestamp).put("status", status).put("message", message))
        while (logs.length() > 30) logs.remove(0)
        record.put("logs", logs)
    }

    private fun parseSubscriptionHeader(value: String): Map<String, Double> {
        if (value.isBlank()) return emptyMap()
        val parts = value.split(";").mapNotNull {
            val pair = it.trim().split("=", limit = 2)
            if (pair.size == 2) pair[0].trim().lowercase(Locale.US) to pair[1].trim().toDoubleOrNull() else null
        }.toMap()
        val used = (parts["upload"] ?: 0.0) + (parts["download"] ?: 0.0)
        return buildMap {
            if (parts.containsKey("upload") || parts.containsKey("download")) put("used", used)
            parts["total"]?.let { put("total", it) }
        }
    }
}
