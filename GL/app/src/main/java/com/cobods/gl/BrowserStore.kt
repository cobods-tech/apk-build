package com.cobods.gl

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(val title: String, val url: String, val time: Long)
data class HistoryEntry(val title: String, val url: String, val time: Long)
data class DownloadEntry(
    val id: Long,
    val title: String,
    val url: String,
    val path: String,
    val mime: String,
    val size: Long,
    val time: Long,
    val status: String
)
data class OfflineSnapshot(val id: Long, val title: String, val url: String, val path: String, val time: Long)
data class NetworkLogEntry(val time: Long, val method: String, val url: String, val status: String, val detail: String = "")

/** Local browser preferences and small JSON indexes. Account credentials are never stored here. */
class BrowserStore(context: Context) {
    private val prefs = context.getSharedPreferences("gl_browser_ui", Context.MODE_PRIVATE)

    var homeUrl: String
        get() = prefs.getString("home_url", DEFAULT_HOME).orEmpty().ifBlank { DEFAULT_HOME }
        set(value) { prefs.edit().putString("home_url", value.trim().ifBlank { DEFAULT_HOME }).apply() }

    var searchName: String
        get() = prefs.getString("search_name", "Google").orEmpty().ifBlank { "Google" }
        set(value) { prefs.edit().putString("search_name", value).apply() }

    var searchPrefix: String
        get() = prefs.getString("search_prefix", "https://www.google.com/search?q=").orEmpty()
            .ifBlank { "https://www.google.com/search?q=" }
        set(value) { prefs.edit().putString("search_prefix", value).apply() }

    var incognito: Boolean
        get() = prefs.getBoolean("incognito", false)
        set(value) { prefs.edit().putBoolean("incognito", value).apply() }

    var desktopMode: Boolean
        get() = prefs.getBoolean("desktop_mode", false)
        set(value) { prefs.edit().putBoolean("desktop_mode", value).apply() }

    var noImages: Boolean
        get() = prefs.getBoolean("no_images", false)
        set(value) { prefs.edit().putBoolean("no_images", value).apply() }

    var userAgentOverride: String
        get() = prefs.getString("ua_override", "").orEmpty()
        set(value) { prefs.edit().putString("ua_override", value.trim()).apply() }

    fun clearUserAgentOverride() {
        prefs.edit().remove("ua_override").apply()
    }

    @Synchronized
    fun bookmarks(): MutableList<Bookmark> {
        val out = mutableListOf<Bookmark>()
        val array = readArray("bookmarks")
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val url = row.optString("url")
            if (url.isBlank()) continue
            out.add(Bookmark(row.optString("title").ifBlank { url }, url, row.optLong("time")))
        }
        return out
    }

    @Synchronized
    fun addBookmark(title: String, url: String): Boolean {
        if (url.isBlank()) return false
        val array = readArray("bookmarks")
        val next = JSONArray()
        next.put(JSONObject().put("title", title.ifBlank { url }).put("url", url).put("time", System.currentTimeMillis()))
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            if (row.optString("url") != url) next.put(row)
            if (next.length() >= 100) break
        }
        prefs.edit().putString("bookmarks", next.toString()).apply()
        return true
    }

    @Synchronized
    fun deleteBookmark(url: String) {
        val array = readArray("bookmarks")
        val next = JSONArray()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            if (row.optString("url") != url) next.put(row)
        }
        prefs.edit().putString("bookmarks", next.toString()).apply()
    }

    @Synchronized
    fun history(): MutableList<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        val array = readArray("history")
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val url = row.optString("url")
            if (url.isBlank()) continue
            out.add(HistoryEntry(row.optString("title").ifBlank { url }, url, row.optLong("time")))
        }
        return out
    }

    @Synchronized
    fun addHistory(title: String, url: String) {
        if (url.isBlank() || !url.startsWith("http", true)) return
        val array = readArray("history")
        val next = JSONArray()
        next.put(JSONObject().put("title", title.ifBlank { url }).put("url", url).put("time", System.currentTimeMillis()))
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            if (row.optString("url") != url) next.put(row)
            if (next.length() >= 200) break
        }
        prefs.edit().putString("history", next.toString()).apply()
    }

    @Synchronized
    fun updateHistoryTitle(url: String, title: String) {
        if (url.isBlank() || title.isBlank()) return
        val array = readArray("history")
        var changed = false
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            if (row.optString("url") == url) {
                val old = row.optString("title")
                if (old != title) {
                    row.put("title", title)
                    changed = true
                }
                break
            }
        }
        if (changed) prefs.edit().putString("history", array.toString()).apply()
    }

    @Synchronized
    fun clearHistory() {
        prefs.edit().remove("history").apply()
    }

    @Synchronized
    fun downloads(): MutableList<DownloadEntry> {
        val out = mutableListOf<DownloadEntry>()
        val array = readArray("downloads")
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            out.add(
                DownloadEntry(
                    id = row.optLong("id"),
                    title = row.optString("title").ifBlank { "下载文件" },
                    url = row.optString("url"),
                    path = row.optString("path"),
                    mime = row.optString("mime").ifBlank { "application/octet-stream" },
                    size = row.optLong("size"),
                    time = row.optLong("time"),
                    status = row.optString("status").ifBlank { "已完成" }
                )
            )
        }
        return out
    }

    @Synchronized
    fun addDownload(entry: DownloadEntry) {
        val array = readArray("downloads")
        val next = JSONArray()
        next.put(downloadJson(entry))
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            if (row.optLong("id") != entry.id) next.put(row)
            if (next.length() >= 100) break
        }
        prefs.edit().putString("downloads", next.toString()).apply()
    }

    @Synchronized
    fun updateDownload(entry: DownloadEntry) = addDownload(entry)

    @Synchronized
    fun removeDownload(id: Long) {
        val array = readArray("downloads")
        val next = JSONArray()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            if (row.optLong("id") != id) next.put(row)
        }
        prefs.edit().putString("downloads", next.toString()).apply()
    }

    @Synchronized
    fun offline(): MutableList<OfflineSnapshot> {
        val out = mutableListOf<OfflineSnapshot>()
        val array = readArray("offline")
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val path = row.optString("path")
            if (path.isBlank()) continue
            out.add(OfflineSnapshot(row.optLong("id"), row.optString("title").ifBlank { "网页快照" }, row.optString("url"), path, row.optLong("time")))
        }
        return out
    }

    @Synchronized
    fun addOffline(entry: OfflineSnapshot) {
        val array = readArray("offline")
        val next = JSONArray()
        next.put(JSONObject().put("id", entry.id).put("title", entry.title).put("url", entry.url).put("path", entry.path).put("time", entry.time))
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            next.put(row)
            if (next.length() >= 50) break
        }
        prefs.edit().putString("offline", next.toString()).apply()
    }

    @Synchronized
    fun deleteOffline(id: Long) {
        val array = readArray("offline")
        val next = JSONArray()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            if (row.optLong("id") != id) next.put(row)
        }
        prefs.edit().putString("offline", next.toString()).apply()
    }

    @Synchronized
    fun networkLogs(): MutableList<NetworkLogEntry> {
        val out = mutableListOf<NetworkLogEntry>()
        val array = readArray("network_logs")
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            out.add(NetworkLogEntry(row.optLong("time"), row.optString("method"), row.optString("url"), row.optString("status"), row.optString("detail")))
        }
        return out
    }

    @Synchronized
    fun addNetworkLog(method: String, url: String, status: String, detail: String = "") {
        val array = readArray("network_logs")
        val next = JSONArray()
        next.put(JSONObject().put("time", System.currentTimeMillis()).put("method", method).put("url", url).put("status", status).put("detail", detail))
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            next.put(row)
            if (next.length() >= 200) break
        }
        prefs.edit().putString("network_logs", next.toString()).apply()
    }

    @Synchronized
    fun clearNetworkLogs() {
        prefs.edit().remove("network_logs").apply()
    }

    private fun readArray(key: String): JSONArray = try {
        JSONArray(prefs.getString(key, "[]") ?: "[]")
    } catch (_: Exception) {
        JSONArray()
    }

    private fun downloadJson(entry: DownloadEntry): JSONObject = JSONObject()
        .put("id", entry.id)
        .put("title", entry.title)
        .put("url", entry.url)
        .put("path", entry.path)
        .put("mime", entry.mime)
        .put("size", entry.size)
        .put("time", entry.time)
        .put("status", entry.status)

    companion object {
        const val DEFAULT_HOME = "https://www.google.com/"
    }
}
