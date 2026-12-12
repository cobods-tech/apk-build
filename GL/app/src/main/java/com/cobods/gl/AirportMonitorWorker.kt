package com.cobods.gl

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class AirportMonitorWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("gl_data", Context.MODE_PRIVATE)
        val accounts = try { JSONArray(prefs.getString("airport_accounts", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        for (i in 0 until accounts.length()) {
            val account = accounts.optJSONObject(i) ?: continue
            val endpoint = account.optString("url").trim()
            if (endpoint.isEmpty() || !(endpoint.startsWith("https://") || endpoint.startsWith("http://"))) continue
            try {
                val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000; readTimeout = 12000; requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                    val token = account.optString("token")
                    if (token.isNotBlank()) setRequestProperty("Authorization", if (token.startsWith("Bearer ")) token else "Bearer $token")
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val data = JSONObject(body)
                val used = firstNumber(data, "used", "usedTraffic", "upload_download", "total_used")
                val total = firstNumber(data, "total", "traffic", "totalTraffic", "quota")
                if (used != null && total != null) {
                    val id = account.optString("id", i.toString())
                    val key = "last_used_$id"
                    val previous = prefs.getFloat(key, -1f).toDouble()
                    val delta = if (previous >= 0 && used >= previous) used - previous else 0.0
                    prefs.edit().putFloat(key, used.toFloat()).putLong("last_check_$id", System.currentTimeMillis()).apply()
                    val limit = account.optDouble("hourlyLimit", 100.0)
                    if (delta >= limit) {
                        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                        val notification = NotificationCompat.Builder(applicationContext, "gl_airport")
                            .setSmallIcon(android.R.drawable.ic_dialog_alert)
                            .setContentTitle("机场流量超出提醒")
                            .setContentText(account.optString("name", "机场账号") + " 本周期消耗约 " + String.format("%.1f", delta) + " GB，已达到 " + limit + " GB 阈值")
                            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
                        manager.notify(id.hashCode(), notification)
                    }
                }
            } catch (_: Exception) { /* A failed endpoint is retried on the next hourly cycle. */ }
        }
        return Result.success()
    }

    private fun firstNumber(o: JSONObject, vararg keys: String): Double? {
        for (key in keys) if (o.has(key) && !o.isNull(key)) {
            val v = o.optDouble(key, Double.NaN)
            if (!v.isNaN()) return v
        }
        return null
    }
}
